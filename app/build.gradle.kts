plugins {
    id("com.android.application")
}

// 中转服务的默认地址，含随机串，所以放在工程外面；没有这个文件时要在 App 里手动填
val relayUrl = rootDir.resolve("../secrets/relay-url.txt").let { if (it.exists()) it.readText().trim() else "" }

// 不用默认的 app/build：Google Drive 在同步 app/build/outputs/apk/release，会占着目录让打包失败，
// 而打包又会清空那个目录，连带删掉云端文件
layout.buildDirectory = rootDir.resolve(".build/app")

android {
    namespace = "com.eric.tool"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.eric.tool"
        minSdk = 26
        targetSdk = 36
        // 手机都是 64 位 ARM，别的架构不打进去，省一大半体积
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 7
        versionName = "1.4"
        buildConfigField("String", "RELAY_URL", "\"$relayUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // 自用 APK，直接用本机 debug 证书签名；换电脑构建会因签名不同而需要先卸载旧版
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    // 离线中文文字识别，模型打在安装包里。微信不给无障碍读文字，自定义规则只能靠它
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
