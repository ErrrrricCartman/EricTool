package com.eric.tool.sms;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从短信正文里取验证码：正文要含「验证码」等关键词，取离关键词最近的 4–8 位数字，
 * 也认 123-456 / 123 456（返回时去掉分隔符）和 AB12CD 这种大写字母加数字。
 * 最初的规则来自 Eric输入法 的 EricOtp.extract，后两种格式是 EricTool v1.2 加的。
 */
public final class CodeExtractor {

    private static final Pattern KEYWORDS = Pattern.compile(
            "验证码|校验码|动态码|确认码|激活码|安全码|认证码|授权码|短信码|动态密码|"
                    + "驗證碼|認證碼|認証コード|確認コード|verification|code|otp|passcode|pin",
            Pattern.CASE_INSENSITIVE);

    /** 前后不能紧挨着字母或数字，避免取到卡号、订单号的一段 */
    private static final Pattern DIGITS = Pattern.compile(
            "(?<![0-9A-Za-z]|[0-9]-)[0-9]{4,8}(?![0-9A-Za-z]|-[0-9])"
                    // 123-456；两种都一样，前后还连着数字段的是电话号码或日期，不要
                    + "|(?<![0-9A-Za-z]|[0-9][- ])[0-9]{3}[- ][0-9]{3}(?![0-9A-Za-z]|[- ][0-9])");

    /** 字母和数字都要有；前面是 / . = _ - 的多半是网址或单号的一段 */
    private static final Pattern MIXED = Pattern.compile(
            "(?<![0-9A-Za-z/.=_-])(?=[A-Z]*[0-9])(?=[0-9]*[A-Z])[0-9A-Z]{5,8}(?![0-9A-Za-z])");

    /** 有纯数字时，只有它离关键词很远、字母数字串又紧挨着关键词，才改用后者 */
    private static final int FAR = 15;
    private static final int NEAR = 5;

    private CodeExtractor() {
    }

    /** 没有关键词或没有合适的数字时返回 null */
    public static String extract(String text) {
        if (text == null || text.isEmpty()) return null;

        List<int[]> keywords = new ArrayList<>();
        Matcher k = KEYWORDS.matcher(text);
        while (k.find()) keywords.add(new int[]{k.start(), k.end()});
        if (keywords.isEmpty()) return null;

        Match digits = nearest(DIGITS, text, keywords);
        Match mixed = nearest(MIXED, text, keywords);
        if (digits == null && mixed == null) return null;
        boolean useMixed = digits == null || (mixed != null && digits.gap > FAR && mixed.gap <= NEAR);
        return useMixed ? mixed.value : digits.value.replaceAll("[- ]", "");
    }

    private static final class Match {
        String value;
        int gap = Integer.MAX_VALUE;
    }

    /** 离任意一个关键词最近的一段，按两段文字之间的间隔算；没有就返回 null */
    private static Match nearest(Pattern pattern, String text, List<int[]> keywords) {
        Match best = new Match();
        Matcher d = pattern.matcher(text);
        while (d.find()) {
            for (int[] kw : keywords) {
                int gap;
                if (d.end() <= kw[0]) gap = kw[0] - d.end();
                else if (d.start() >= kw[1]) gap = d.start() - kw[1];
                else gap = 0;
                if (gap < best.gap) {
                    best.gap = gap;
                    best.value = d.group();
                }
            }
        }
        return best.value == null ? null : best;
    }
}
