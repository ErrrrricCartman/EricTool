package com.eric.tool.skip

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.annotation.TargetApi
import com.eric.tool.R
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 某个 App 切到前台后，在一小段时间窗口内反复查找"跳过"按钮并点击。
 * 窗口之外完全不扫描，所以平时不耗电，也不会误点使用过程中的"跳过"。
 *
 * 会话状态只在 worker 线程读写。
 */
class SkipService : AccessibilityService() {

    /** MINI_AD：小程序的开屏广告；RULE：用户定义的自动点击规则，一条一个会话。各自计时，互不影响。 */
    private enum class Mode { APP, MINI_AD, RULE }

    private class Session(
        val key: String,
        val pkg: String,
        var label: String,
        val mode: Mode,
        var startedAt: Long,
        var until: Long,
        val rule: ClickRule? = null,
    ) {
        /** 规则专用：这一轮里看到过小程序的胶囊按钮。 */
        var capsuleSeen = false

        var skipped = 0
        var attempts = 0
        var pending: Pending? = null

        /** 这一轮首次看到按钮的时间，0 表示当前没看到。 */
        var seenAt = 0L

        /** 上一次扫描时按钮的位置，用来确认它已经停稳。 */
        var lastBounds = Rect()
        val dumps = StringBuilder()
        var dumpCount = 0
        var lastScanAt = 0L

        /** 已经靠截图认出过按钮，这一轮就一直用截图判断它还在不在。 */
        var byVision = false
        var shots = 0
        var shotMillis = 0L
        var shotFailed = false
        var bestScore = 0f
        var lastHitX = 0f
        var lastHitY = 0f

        val mini get() = mode == Mode.MINI_AD
    }

    private class Pending(val matched: String, val at: Long)

    private class Target(val node: AccessibilityNodeInfo, val matched: String)

    private lateinit var store: Store
    private lateinit var bubble: Bubble
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler

    private val sessions = HashMap<String, Session>()
    private var lastForeground = ""
    private var launchers = emptySet<String>()
    private var keyboards = emptySet<String>()

    @Volatile
    private var activePackages = emptySet<String>()

    private val matcher by lazy {
        AdVision.Matcher(Gray.decode(resources.openRawResource(R.raw.ad_skip).use { it.readBytes() }))
    }
    private val capsule by lazy {
        AdVision.capsuleMatcher(Gray.decode(resources.openRawResource(R.raw.mini_capsule).use { it.readBytes() }))
    }
    private val recognizer by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private var lastShotAt = 0L
    private var lastOcrAt = 0L

    /** 每条规则上次点成功的时间。返回上一页时按钮可能还在，隔一阵才能再点，免得来回跳。 */
    private val ruleDoneAt = HashMap<Long, Long>()

    /** 上一次看到的微信窗口，用来在收不到切换事件时发现它换了界面。 */
    private var lastWechatWindow = -1

    /** 微信最近的窗口类名，只在诊断模式下记录。 */
    private val wechatEvents = ArrayDeque<String>()

    private val scanTask = Runnable { scan() }
    private var nextScanAt = Long.MAX_VALUE
    private val foregroundCheckQueued = AtomicBoolean()

    private val unlockReceiver = object : BroadcastReceiver() {
        // 锁屏再解锁回到同一个 App，不会有切换事件，但 App 可能会补一个开屏广告
        override fun onReceive(context: Context, intent: Intent) {
            worker.post { if (lastForeground.isNotEmpty()) startSession(lastForeground) }
        }
    }

    override fun onServiceConnected() {
        store = Store(this)
        bubble = Bubble(this)
        thread = HandlerThread("skip-worker").apply { start() }
        worker = Handler(thread.looper)
        registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
        worker.post { refreshSystemPackages() }
        instance = this
        Log.i(TAG, "service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
            unregisterReceiver(unlockReceiver)
            worker.removeCallbacksAndMessages(null)
            thread.quitSafely()
        }
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (foregroundCheckQueued.compareAndSet(false, true)) {
                worker.postDelayed(::checkForeground, FOREGROUND_CHECK_DELAY)
            }
            return
        }
        val pkg = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val cls = event.className?.toString().orEmpty()
            worker.post { onWindowChanged(pkg, cls) }
        } else if (pkg in activePackages) {
            requestScan(EVENT_DELAY)
        }
    }

    /**
     * 兜底：切换事件由各个 App（包括桌面）自己发出，不保证一定收得到。
     * 漏掉"回到桌面"的话，再次打开同一个 App 就不会重新检测，所以窗口有变化时主动核对一次。
     */
    private fun checkForeground() {
        foregroundCheckQueued.set(false)
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        onWindowChanged(pkg, "")
        // 微信藏起界面内容时，切换事件也不一定带得出小程序的类名，窗口换了就重新检测一轮
        if (pkg == WECHAT && root.windowId != lastWechatWindow) {
            lastWechatWindow = root.windowId
            if (isBlank(listOf(root)) && sessions.values.none { it.pkg == pkg && it.mini }) {
                // 正在找的那一轮接着用，只延长时间；重来会丢掉"已经看到按钮"的状态
                val running = sessions[pkg]
                if (running == null) startSession(pkg)
                else {
                    running.until = maxOf(running.until, SystemClock.uptimeMillis() + VISION_WINDOW)
                    openRules(pkg)
                }
            }
        }
    }

    private fun onWindowChanged(pkg: String, cls: String) {
        if (pkg == WECHAT && cls.isNotEmpty() && store.diagnose) {
            wechatEvents += "${SystemClock.uptimeMillis()} $cls"
            if (wechatEvents.size > 20) wechatEvents.removeFirst()
        }
        if (pkg in IGNORED || pkg in keyboards) return
        // 自己的提示气泡也会触发窗口事件，只有真正的界面才算切到前台
        if (pkg == packageName && !cls.startsWith("com.eric.tool.")) return

        val switched = pkg != lastForeground
        // 部分 App 从小组件返回、热启动时会单独拉起广告页，包名没变也要重新计时
        val splashPage = cls.contains("splash", ignoreCase = true)
        // 小程序和微信同一个包名，从微信里打开时也不算切换
        val mini = SkipMatcher.isMiniProgram(cls)
        // 离开了小程序：回到聊天等界面后不能再找小程序里的按钮
        if (!mini && (switched || isActivity(pkg, cls))) endMiniSessions(pkg)
        if (!switched && !splashPage && !mini) return

        if (switched) {
            sessions.values.filter { it.pkg == lastForeground }.forEach { onLeft(it, pkg) }
            if (pkg in launchers) refreshSystemPackages()
        }
        lastForeground = pkg
        startSession(pkg, mini)
    }

    private fun startSession(pkg: String, mini: Boolean = false) {
        if (!store.enabled || pkg == packageName || pkg in launchers || pkg in store.excluded) return
        // 小程序加载要几秒，广告出来得晚，微信至少盯 15 秒
        val window = maxOf(store.windowSeconds * 1000L, if (pkg == WECHAT) VISION_WINDOW else 0)
        if (mini) {
            val label = getString(R.string.mini_program_label, labelOf(pkg))
            // 从微信切进来的那一轮用的是普通 App 的宽松条件，小程序里不能继续用
            sessions.remove(pkg)
            if (pkg == WECHAT && sessions["$pkg#ad"] == null) visionTip(getString(R.string.vision_start))
            openSession("$pkg#ad", pkg, label, Mode.MINI_AD, window)
        } else {
            openSession(pkg, pkg, labelOf(pkg), Mode.APP, window)
        }
        openRules(pkg)
        updateActivePackages()
        Log.d(TAG, "session start $pkg${if (mini) " (mini program)" else ""}")
        requestScan(0)
    }

    /** 每换一次界面，规则都重新计时。微信里只在小程序中找，由截图里的胶囊按钮确认。 */
    private fun openRules(pkg: String) {
        val now = SystemClock.uptimeMillis()
        for (rule in store.rules) {
            if (!rule.enabled || !(rule.anyApp || pkg == WECHAT)) continue
            if (now - (ruleDoneAt[rule.id] ?: -RULE_COOLDOWN) < RULE_COOLDOWN) continue
            openSession("$pkg#rule${rule.id}", pkg, labelOf(pkg), Mode.RULE, rule.seconds * 1000L, rule)
        }
        updateActivePackages()
    }

    private fun openSession(
        key: String, pkg: String, label: String, mode: Mode, window: Long, rule: ClickRule? = null,
    ) {
        val now = SystemClock.uptimeMillis()
        val old = sessions[key]
        if (old?.pending != null) {
            // 上次打开的检测窗口还没结束，轮询可能抢在切换事件之前就点了。
            // 点击结果还没确认，保留状态，只更新时间
            old.startedAt = now
            old.until = now + window
        } else {
            old?.let { saveDump(it) }
            sessions[key] = Session(key, pkg, label, mode, now, now + window, rule)
        }
    }

    private fun endMiniSessions(pkg: String) {
        sessions.values.filter { it.pkg == pkg && it.mini }.forEach {
            saveDump(it)
            sessions.remove(it.key)
            Log.d(TAG, "session end ${it.key}")
        }
        updateActivePackages()
    }

    private fun updateActivePackages() {
        activePackages = sessions.values.map { it.pkg }.toSet()
    }

    /** 弹窗、控件也会发窗口事件，类名能对上清单里的 Activity 才算真的换了界面。 */
    private fun isActivity(pkg: String, cls: String): Boolean =
        cls.isNotEmpty() && runCatching { packageManager.getActivityInfo(ComponentName(pkg, cls), 0) }.isSuccess

    /** 点击之后立刻切到另一个 App，说明点到的是广告本身。 */
    private fun onLeft(session: Session, next: String) {
        val pending = session.pending ?: return
        session.pending = null
        if (next !in launchers && next != packageName && SystemClock.uptimeMillis() - pending.at < 1500) {
            report(session, pending, misfire = true)
        }
    }

    /** 只会把下一次扫描提前，不会推迟：倒计时会不停触发界面事件，一直重排就永远扫不到了。 */
    @Synchronized
    private fun requestScan(delay: Long) {
        val at = SystemClock.uptimeMillis() + delay
        if (at >= nextScanAt) return
        nextScanAt = at
        worker.removeCallbacks(scanTask)
        worker.postAtTime(scanTask, at)
    }

    @Synchronized
    private fun onScanStarted() {
        nextScanAt = Long.MAX_VALUE
    }

    private fun scan() {
        onScanStarted()
        val now = SystemClock.uptimeMillis()
        sessions.values.filter { now >= it.until }.forEach {
            saveDump(it)
            sessions.remove(it.key)
        }
        updateActivePackages()
        if (sessions.isEmpty()) return

        val roots = appRoots().groupBy { it.packageName?.toString().orEmpty() }
        var ad: Session? = null
        val rules = ArrayList<Session>()
        for (session in sessions.values.toList()) {
            val own = roots[session.pkg]
            when {
                needsVision(session, own) -> {
                    if (store.diagnose) collectDump(session, own.orEmpty())
                    ad = session
                }
                session.mode == Mode.RULE && session.pkg == WECHAT -> if (lastForeground == WECHAT) rules += session
                own != null -> handle(session, own)
            }
        }
        if (ad != null || rules.isNotEmpty()) shoot(ad, rules)
        requestScan(POLL_INTERVAL)
    }

    private fun appRoots(): List<AccessibilityNodeInfo> {
        val roots = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
        return roots.ifEmpty { listOfNotNull(rootInActiveWindow) }
    }

    private fun handle(session: Session, roots: List<AccessibilityNodeInfo>) {
        val now = SystemClock.uptimeMillis()
        if (session.mode == Mode.RULE) {
            // 可能要盯很久，而且每次都得完整遍历网页，放慢一点省电
            if (now - session.lastScanAt < RULE_INTERVAL) return
            session.lastScanAt = now
        }
        if (store.diagnose) collectDump(session, roots)

        val pending = session.pending
        val target = when (session.mode) {
            Mode.APP -> findTarget(session.pkg, roots)
            Mode.MINI_AD -> findMiniAd(roots)
            Mode.RULE -> findRule(session.rule!!, roots)
        }

        if (target == null) {
            session.seenAt = 0
            if (pending != null) onGone(session, pending, now)
            return
        }
        if (session.seenAt == 0L) session.seenAt = now
        if (session.mode != Mode.APP && now - session.seenAt < MINI_CLICK_DELAY) return
        if (pending != null && now - pending.at < if (session.mode != Mode.APP) MINI_CLICK_DELAY else CLICK_SETTLE) return
        if (session.attempts >= MAX_ATTEMPTS) return

        val bounds = Rect().also { target.node.getBoundsInScreen(it) }
        val settled = bounds == session.lastBounds && now - session.startedAt >= WINDOW_ANIMATION
        session.lastBounds = bounds

        // 先走控件点击，没反应再模拟手指点按，两种方式交替
        val clickable = if (session.attempts % 2 == 0) clickableNear(target.node, wide = session.mode == Mode.RULE) else null
        val how = if (clickable != null) {
            // 不看返回值：对方主线程正忙时会超时返回 false，但点击其实可能已经生效。
            // 统一等 CLICK_SETTLE 之后看按钮还在不在
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            "action"
        } else {
            if (!settled || !tap(target.node)) return
            "tap"
        }
        session.attempts++
        session.pending = Pending(target.matched, now)
        Log.i(TAG, "click ${session.pkg} [${target.matched}] by $how, attempt ${session.attempts}, +${now - session.startedAt}ms")
    }

    /** 按钮消失，说明点击生效。 */
    private fun onGone(session: Session, pending: Pending, now: Long) {
        session.pending = null
        session.attempts = 0
        session.skipped++
        // 有的 App 会连放两个广告，再多盯几秒
        val done = session.mode == Mode.RULE || session.skipped >= MAX_SKIPS
        session.rule?.let {
            ruleDoneAt[it.id] = SystemClock.uptimeMillis()
            store.addVisionStep(getString(R.string.rule_done, it.text))
        }
        session.until = if (done) now else minOf(session.until, now + AFTER_SKIP)
        report(session, pending, misfire = false)
        if (session.byVision) store.addVisionStep(getString(R.string.vision_done))
    }

    // region 截图识别

    /** 微信只给一个空壳节点，没有文字也没有子控件。 */
    private fun isBlank(roots: List<AccessibilityNodeInfo>): Boolean =
        roots.all { it.childCount == 0 && it.text.isNullOrEmpty() }

    private fun needsVision(session: Session, roots: List<AccessibilityNodeInfo>?): Boolean {
        if (Build.VERSION.SDK_INT < 30 || session.pkg != WECHAT || session.mode == Mode.RULE) return false
        if (lastForeground != WECHAT) return false
        if (session.byVision) return true
        // 已经按控件点过，由 handle 确认结果
        if (session.pending != null) return false
        if (roots == null || isBlank(roots)) return true
        return session.mode == Mode.MINI_AD && findMiniAd(roots) == null
    }

    /** 一张截图同时给两边用：[ad] 找开屏广告的"跳过"，[rules] 用文字识别找自定义按钮。 */
    private fun shoot(ad: Session?, rules: List<Session>) {
        if (Build.VERSION.SDK_INT < 30) return
        val now = SystemClock.uptimeMillis()
        if (now - lastShotAt < if (ad != null) SHOT_INTERVAL else OCR_INTERVAL) return
        lastShotAt = now
        val owner = ad ?: rules.first()
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, { worker.post(it) }, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val full = runCatching { toBitmap(result) }.onFailure { Log.w(TAG, "vision failed", it) }.getOrNull()
                    if (full == null) {
                        note(owner, now, "no image")
                        return onShotFailed(owner, getString(R.string.vision_no_image))
                    }
                    val hit = locateAd(full)
                    if (ad != null && sessions[ad.key] === ad) {
                        ad.shotMillis += SystemClock.uptimeMillis() - now
                        onShot(ad, hit)
                        note(ad, now, "score=%.2f at %.0f,%.0f".format(hit.score, hit.x, hit.y))
                        onVision(ad, hit, now)
                    }
                    val live = rules.filter { sessions[it.key] === it }
                    if (!(live.isNotEmpty() && readText(live, full, hit.score >= AdVision.THRESHOLD, now))) full.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    note(owner, now, "screenshot error $errorCode")
                    // 截得太频繁，下次就好，不算故障
                    if (errorCode != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) onShotFailed(owner, "错误 $errorCode")
                }
            })
        }.onFailure {
            note(owner, now, "screenshot threw $it")
            onShotFailed(owner, it.javaClass.simpleName)
        }
    }

    /** 返回 true 表示图片交给了文字识别，由它用完后回收。 */
    private fun readText(rules: List<Session>, full: Bitmap, adVisible: Boolean, now: Long): Boolean {
        val score = capsule.find(strip(full, AdVision.CAPSULE_LEFT, 1f)).score
        rules.forEach { note(it, now, "capsule=%.2f".format(score)) }
        if (score < AdVision.CAPSULE_THRESHOLD) {
            // 换了界面这么久还不是小程序，多半是聊天之类，不用再截屏
            rules.filter { !it.capsuleSeen && now - it.startedAt > NO_CAPSULE_LIMIT }.forEach { it.until = now }
            return false
        }
        val fresh = rules.filter { !it.capsuleSeen }
        if (fresh.isNotEmpty()) {
            fresh.forEach { it.capsuleSeen = true }
            visionTip(getString(R.string.rule_start, fresh.joinToString("、") { "“${it.rule!!.text}”" }))
        }
        // 广告盖着的时候不找，免得点到广告上
        if (adVisible || now - lastOcrAt < OCR_INTERVAL) return false
        lastOcrAt = now
        return runCatching {
            recognizer.process(InputImage.fromBitmap(full, 0)).addOnCompleteListener({ worker.post(it) }) { task ->
                full.recycle()
                if (task.isSuccessful) {
                    val lines = task.result.textBlocks.flatMap { it.lines }
                        .mapNotNull { line -> line.boundingBox?.let { line.text to it } }
                    onText(rules, lines, now)
                } else {
                    onShotFailed(rules.first(), task.exception?.javaClass?.simpleName ?: "OCR")
                }
            }
        }.onFailure { onShotFailed(rules.first(), it.javaClass.simpleName) }.isSuccess
    }

    /** [now] 是截图的时间。 */
    private fun onText(rules: List<Session>, lines: List<Pair<String, Rect>>, now: Long) {
        for (session in rules) {
            if (sessions[session.key] !== session) continue
            val rule = session.rule!!
            note(session, now, "ocr ${lines.size} lines")
            val pending = session.pending
            // 标题和按钮文字相同时，按钮一般在下面
            val box = lines.filter { SkipMatcher.matchesRule(it.first, rule.text) }.maxByOrNull { it.second.centerY() }?.second
            if (box == null) {
                session.seenAt = 0
                if (pending != null) onGone(session, pending, now)
                continue
            }
            val x = box.exactCenterX()
            val y = box.exactCenterY()
            val steady = session.seenAt != 0L && abs(x - session.lastHitX) < 12 && abs(y - session.lastHitY) < 12
            if (session.seenAt == 0L) {
                session.seenAt = now
                if (session.attempts == 0) visionTip(getString(R.string.rule_found, rule.text))
            }
            session.lastHitX = x
            session.lastHitY = y
            // 看到了就要点完、确认完再结束
            session.until = maxOf(session.until, SystemClock.uptimeMillis() + VISION_EXTEND)
            if (!steady || (pending != null && now - pending.at < MINI_CLICK_DELAY)) continue
            if (session.attempts >= MAX_RULE_ATTEMPTS) {
                visionTip(getString(R.string.rule_stuck, rule.text, session.attempts))
                ruleDoneAt[rule.id] = SystemClock.uptimeMillis()
                session.pending = null
                session.until = now
                continue
            }
            if (!canTapNow(session, now) || !tapAt(x, y)) continue
            session.attempts++
            session.pending = Pending(rule.text, SystemClock.uptimeMillis())
            visionTip(getString(R.string.rule_tap, rule.text, session.attempts))
            return    // 点完界面会变，其他规则等下一张截图
        }
    }

    /** 截图太旧，或者人已经离开，就不点。 */
    private fun canTapNow(session: Session, shotAt: Long): Boolean {
        if (SystemClock.uptimeMillis() - shotAt > SHOT_MAX_AGE || lastForeground != session.pkg) return false
        val active = rootInActiveWindow?.packageName?.toString()
        return active == null || active == session.pkg
    }

    private fun onShot(session: Session, hit: AdVision.Hit) {
        if (session.shots++ == 0) visionTip(getString(R.string.vision_looking))
        session.bestScore = maxOf(session.bestScore, hit.score)
        if (hit.score >= AdVision.THRESHOLD && !session.byVision) visionTip(getString(R.string.vision_found))
    }

    private fun onShotFailed(session: Session, reason: String) {
        if (session.shotFailed) return
        session.shotFailed = true
        visionTip(getString(R.string.vision_failed, reason))
    }

    /** 每一步都弹提示并留记录，分得清做了还是没做。 */
    private fun visionTip(text: String, popup: Boolean = true) {
        store.addVisionStep(text)
        if (popup && store.visionTips) bubble.show(text)
    }

    /** 一轮结束时留下结论，没点成也能在设置页看到原因。 */
    private fun summarizeVision(session: Session) {
        val rule = session.rule
        if (rule != null) {
            // 换界面会重新计时，只有真的到了时间才算没找到
            if (session.capsuleSeen && session.skipped == 0 && session.attempts == 0 && SystemClock.uptimeMillis() >= session.until) {
                visionTip(getString(R.string.rule_none, rule.text, rule.seconds), popup = lastForeground == session.pkg)
            }
            return
        }
        if (session.shots == 0) return
        val text = when {
            session.skipped > 0 -> null    // 跳过成功时已经提示过
            session.byVision -> getString(R.string.vision_tapped, session.attempts)
            else -> getString(R.string.vision_none, session.shots, session.bestScore, session.shotMillis / session.shots)
        }
        // 已经离开微信就只留记录，不在别的界面上弹
        if (text != null) visionTip(text, popup = lastForeground == session.pkg)
        session.shots = 0
    }

    /** 设置页的"测试截屏"，结果在主线程回调。 */
    fun testVision(done: (String) -> Unit) {
        fun finish(text: String) = mainExecutor.execute { done(text) }
        if (Build.VERSION.SDK_INT < 30) return finish(getString(R.string.vision_unsupported))
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, { worker.post(it) }, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val at = SystemClock.uptimeMillis()
                    val hit = runCatching { toBitmap(result)?.let { locateAd(it) } }.getOrNull()
                    finish(
                        if (hit == null) getString(R.string.vision_failed, getString(R.string.vision_no_image))
                        else getString(R.string.vision_test_ok, SystemClock.uptimeMillis() - at)
                    )
                }

                override fun onFailure(errorCode: Int) = finish(getString(R.string.vision_failed, "错误 $errorCode"))
            })
        }.onFailure { finish(getString(R.string.vision_failed, it.javaClass.simpleName)) }
    }

    val canScreenshot: Boolean
        get() = Build.VERSION.SDK_INT >= 30 &&
            (serviceInfo?.capabilities ?: 0) and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0

    /** 截图只在内存里用，不保存。横屏不处理。 */
    @TargetApi(30)
    private fun toBitmap(result: ScreenshotResult): Bitmap? {
        val full = result.hardwareBuffer.use { buffer ->
            val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return null
            hardware.copy(Bitmap.Config.ARGB_8888, false).also { hardware.recycle() }
        } ?: return null
        if (full.width > full.height) return null.also { full.recycle() }
        return full
    }

    /** 裁出屏幕顶部的一条，缩到和模板一样的比例，转成灰度。 */
    private fun strip(full: Bitmap, left: Float, right: Float): Gray {
        val scale = AdVision.SCREEN_WIDTH / full.width.toFloat()
        val x = (full.width * left).toInt()
        val strip = Bitmap.createBitmap(
            full, x, 0, (full.width * right).toInt() - x, (full.height * AdVision.STRIP_HEIGHT).toInt(),
            Matrix().apply { setScale(scale, scale) }, true,
        )
        val px = IntArray(strip.width * strip.height)
        strip.getPixels(px, 0, strip.width, 0, 0, strip.width, strip.height)
        for (i in px.indices) {
            val c = px[i]
            px[i] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return Gray(strip.width, strip.height, px).also { if (strip !== full) strip.recycle() }
    }

    /** 返回的坐标已经换算成屏幕像素。 */
    private fun locateAd(full: Bitmap): AdVision.Hit {
        val scale = AdVision.SCREEN_WIDTH / full.width.toFloat()
        val hit = matcher.find(strip(full, 0f, AdVision.STRIP_WIDTH), quick = true)
        return AdVision.Hit(hit.score, hit.x / scale, hit.y / scale)
    }

    /** [now] 是截图的时间。 */
    private fun onVision(session: Session, hit: AdVision.Hit, now: Long) {
        val pending = session.pending
        if (hit.score < AdVision.THRESHOLD) {
            session.seenAt = 0
            if (pending != null) onGone(session, pending, now)
            return
        }
        val steady = session.seenAt != 0L && abs(hit.x - session.lastHitX) < 6 && abs(hit.y - session.lastHitY) < 6
        session.lastHitX = hit.x
        session.lastHitY = hit.y
        session.byVision = true
        // 看到了就一定要点完、确认完再结束
        session.until = maxOf(session.until, SystemClock.uptimeMillis() + VISION_EXTEND)
        if (session.mode == Mode.APP) session.label = getString(R.string.mini_program_label, labelOf(session.pkg))
        if (session.seenAt == 0L) session.seenAt = now
        if (!steady || now - session.seenAt < MINI_CLICK_DELAY) return
        if (pending != null && now - pending.at < MINI_CLICK_DELAY) return
        if (session.attempts >= MAX_ATTEMPTS) return
        if (!canTapNow(session, now) || !tapAt(hit.x, hit.y)) return
        session.attempts++
        session.pending = Pending(getString(R.string.vision_matched), SystemClock.uptimeMillis())
        note(session, now, "tap, attempt ${session.attempts}")
        visionTip(getString(R.string.vision_tap, session.attempts))
    }

    private fun note(session: Session, at: Long, text: String) {
        Log.d(TAG, "vision ${session.key} $text")
        if (store.diagnose && session.dumps.length < MAX_DUMP_CHARS) {
            session.dumps.append("vision +${at - session.startedAt}ms (${SystemClock.uptimeMillis() - at}ms) $text\n")
        }
    }

    // endregion

    // region 查找

    private fun matchNode(node: AccessibilityNodeInfo, rule: AppRule? = null): Match {
        if (!node.isVisibleToUser) return Match.NONE
        val metrics = resources.displayMetrics
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        return SkipMatcher.match(node.toFacts(bounds), metrics.widthPixels, metrics.heightPixels, rule)
    }

    /**
     * 小程序里什么界面都可能有"跳过"，所以要求同一屏上还有单独的"广告"二字才认。
     * 两段文字都是微信自己画的原生控件，按文字检索就能拿到；检索不到再完整遍历。
     */
    private fun findMiniAd(roots: List<AccessibilityNodeInfo>): Target? {
        fun pick(nodes: List<AccessibilityNodeInfo>): Target? {
            if (nodes.none { it.isVisibleToUser && SkipMatcher.isAdLabel(it.text?.toString()) }) return null
            return nodes.firstOrNull { matchNode(it) != Match.NONE }?.let { Target(it, it.describe()) }
        }
        for (root in roots) {
            pick((KEYWORDS + AD_LABEL).flatMap { root.findAccessibilityNodeInfosByText(it) })?.let { return it }
            val all = ArrayList<AccessibilityNodeInfo>()
            walk(root) { node, _ -> all += node }
            pick(all)?.let { return it }
        }
        return null
    }

    /** 网页按文字检索拿不到，只能完整遍历。标题和按钮文字相同时优先取能点的那个。 */
    private fun findRule(rule: ClickRule, roots: List<AccessibilityNodeInfo>): Target? {
        val metrics = resources.displayMetrics
        val bounds = Rect()
        for (root in roots) {
            val found = ArrayList<AccessibilityNodeInfo>()
            walk(root, MAX_NODES_MINI) { node, _ ->
                val hit = SkipMatcher.matchesRule(node.text?.toString(), rule.text) ||
                    SkipMatcher.matchesRule(node.contentDescription?.toString(), rule.text)
                if (hit && node.isVisibleToUser && !node.isEditable) {
                    node.getBoundsInScreen(bounds)
                    if (SkipMatcher.fitsButton(
                            bounds.width(), bounds.height(), metrics.widthPixels, metrics.heightPixels, wide = true,
                        )
                    ) found += node
                }
            }
            val best = found.firstOrNull { clickableNear(it, wide = true) != null } ?: found.lastOrNull()
            if (best != null) return Target(best, best.describe())
        }
        return null
    }

    private fun findTarget(pkg: String, roots: List<AccessibilityNodeInfo>): Target? {
        val rule = SkipMatcher.APP_RULES[pkg]

        for (root in roots) {
            // 快速路径：由对方 App 自己检索，一次跨进程调用就能拿到结果
            val quick = ArrayList<AccessibilityNodeInfo>()
            rule?.ids?.forEach { quick += root.findAccessibilityNodeInfosByViewId("$pkg:id/$it") }
            KEYWORDS.forEach { quick += root.findAccessibilityNodeInfosByText(it) }
            quick.firstOrNull { matchNode(it, rule) == Match.STRONG }?.let { return Target(it, it.describe()) }

            // 完整遍历：WebView、Compose 不支持上面的检索；弱匹配也需要整屏文字来判断
            var weak: AccessibilityNodeInfo? = null
            val texts = ArrayList<String>()
            walk(root) { node, _ ->
                if (node.isVisibleToUser) {
                    node.text?.let { texts += it.toString() }
                    when (matchNode(node, rule)) {
                        Match.STRONG -> return Target(node, node.describe())
                        Match.WEAK -> if (weak == null) weak = node
                        Match.NONE -> Unit
                    }
                }
            }
            weak?.let { if (SkipMatcher.contextAllows(texts)) return Target(it, it.describe()) }
        }
        return null
    }

    private inline fun walk(
        root: AccessibilityNodeInfo,
        maxNodes: Int = MAX_NODES,
        visit: (AccessibilityNodeInfo, Int) -> Unit,
    ) {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var count = 0
        while (queue.isNotEmpty() && count++ < maxNodes) {
            val (node, depth) = queue.removeFirst()
            visit(node, depth)
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it to depth + 1) }
        }
    }

    private fun AccessibilityNodeInfo.toFacts(bounds: Rect) = NodeFacts(
        text = text?.toString(),
        desc = contentDescription?.toString(),
        viewId = viewIdResourceName,
        width = bounds.width(),
        height = bounds.height(),
        editable = isEditable,
        childCount = childCount,
    )

    private fun AccessibilityNodeInfo.describe(): String =
        listOf(text, contentDescription).firstOrNull { !it.isNullOrBlank() }?.toString()?.trim()
            ?: viewIdResourceName?.substringAfter(":id/").orEmpty()

    // endregion

    // region 点击

    /**
     * 调用前必须确认窗口已停稳：打开动画期间节点坐标和屏幕实际位置对不上，
     * 会点到广告上，甚至点穿到桌面。
     */
    private fun tap(node: AccessibilityNodeInfo): Boolean {
        // 重新向对方 App 确认按钮还在，避免它刚消失就点到后面的内容
        if (!node.refresh() || !node.isVisibleToUser) return false
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        return tapAt(bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /** 文字本身不可点时找外层的小容器；外层太大就放弃，那多半是整张广告。 */
    private fun clickableNear(node: AccessibilityNodeInfo, wide: Boolean = false): AccessibilityNodeInfo? {
        val metrics = resources.displayMetrics
        val bounds = Rect()
        var current: AccessibilityNodeInfo? = node
        repeat(4) {
            val n = current ?: return null
            n.getBoundsInScreen(bounds)
            if (!SkipMatcher.fitsButton(bounds.width(), bounds.height(), metrics.widthPixels, metrics.heightPixels, wide)) {
                return null
            }
            if (n.isClickable) return n
            current = n.parent
        }
        return null
    }

    // endregion

    private fun report(session: Session, pending: Pending, misfire: Boolean) {
        Log.i(TAG, "${if (misfire) "MISFIRE" else "skipped"} ${session.pkg} [${pending.matched}]")
        store.addRecord(
            SkipRecord(
                System.currentTimeMillis(), session.pkg, session.label, pending.matched,
                (pending.at - session.startedAt).coerceAtLeast(0), misfire,
            ),
            counted = session.mode != Mode.RULE,
        )
        if (misfire || !store.showBubble) return
        bubble.show(
            if (session.mode == Mode.RULE) getString(R.string.bubble_clicked, pending.matched)
            else getString(R.string.bubble_skipped, session.label)
        )
    }

    private fun labelOf(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun refreshSystemPackages() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        launchers = packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
        keyboards = getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }.toSet()
    }

    // region 诊断

    private fun collectDump(session: Session, roots: List<AccessibilityNodeInfo>) {
        val elapsed = SystemClock.uptimeMillis() - session.startedAt
        val times = if (session.mode == Mode.RULE) DUMP_AT_RULE else DUMP_AT
        if (session.dumpCount >= times.size || elapsed < times[session.dumpCount]) return
        session.dumpCount++
        val bounds = Rect()
        session.dumps.append("===== +${elapsed}ms, windows=${roots.size}\n")
        roots.forEach { root ->
            walk(root, if (session.mode != Mode.APP) MAX_NODES_MINI else MAX_NODES) { node, depth ->
                node.getBoundsInScreen(bounds)
                session.dumps.append("  ".repeat(depth))
                    .append(node.className?.toString()?.substringAfterLast('.'))
                    .append(" id=").append(node.viewIdResourceName?.substringAfter(":id/"))
                    .append(" text=").append(node.text?.take(40))
                    .append(" desc=").append(node.contentDescription?.take(40))
                    .append(" click=").append(node.isClickable)
                    .append(" visible=").append(node.isVisibleToUser)
                    .append(' ').append(bounds.toShortString()).append('\n')
            }
        }
    }

    private fun saveDump(session: Session) {
        summarizeVision(session)
        if (session.dumps.isEmpty()) return
        runCatching {
            val dir = File(getExternalFilesDir(null), "diag").apply { mkdirs() }
            File(dir, "${System.currentTimeMillis()}_${session.key.replace('#', '_')}.txt")
                .writeText("${session.label} ${session.pkg} skipped=${session.skipped}\n" +
                    "mode=${session.mode} start=${session.startedAt} sdk=${Build.VERSION.SDK_INT} capabilities=${serviceInfo?.capabilities}\n" +
                    wechatEvents.joinToString("") { "event $it\n" } + session.dumps)
            dir.listFiles().orEmpty().sortedByDescending { it.name }.drop(MAX_DUMP_FILES).forEach { it.delete() }
        }.onFailure { Log.w(TAG, "save dump failed", it) }
    }

    // endregion

    companion object {
        const val TAG = "EricTool"

        @Volatile
        var instance: SkipService? = null
            private set

        private const val WECHAT = "com.tencent.mm"

        /** 系统限制两次截图至少隔 333 毫秒（Android 11 是 1 秒，太快只会失败一次，不影响下次）。 */
        private const val SHOT_INTERVAL = 400L
        private const val SHOT_MAX_AGE = 1500L
        private const val VISION_WINDOW = 15_000L
        private const val VISION_EXTEND = 5_000L
        private const val MAX_DUMP_CHARS = 500_000

        private const val POLL_INTERVAL = 250L
        private const val EVENT_DELAY = 60L
        private const val FOREGROUND_CHECK_DELAY = 300L
        private const val CLICK_SETTLE = 400L
        private const val WINDOW_ANIMATION = 700L

        /** 小程序的"跳过"刚出现时点了没反应，出现后等这么久再点，两次点击之间也隔这么久。 */
        private const val MINI_CLICK_DELAY = 800L

        private const val RULE_INTERVAL = 500L
        private const val RULE_COOLDOWN = 30_000L
        private const val MAX_RULE_ATTEMPTS = 3
        private const val OCR_INTERVAL = 900L
        private const val NO_CAPSULE_LIMIT = 10_000L
        private const val AFTER_SKIP = 4000L
        private const val TAP_DURATION = 50L
        private const val MAX_ATTEMPTS = 6
        private const val MAX_SKIPS = 3
        private const val MAX_NODES = 800
        private const val MAX_NODES_MINI = 2000
        private const val MAX_DUMP_FILES = 10
        private val DUMP_AT = longArrayOf(500, 1500, 3000, 5000)
        private val DUMP_AT_RULE = longArrayOf(8000, 15000, 30000, 50000)

        private val KEYWORDS = listOf("跳过", "跳過", "skip", "关闭广告")
        private const val AD_LABEL = "广告"

        /** 这些包的窗口会盖在别的 App 上面，但不代表用户切换了 App。 */
        private val IGNORED = setOf(
            "android",
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.lbe.security.miui",
            "com.miui.securitycenter",
        )
    }
}
