plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val baseUrl = ((project.findProperty("netsightBaseUrl") as String?) ?: "http://115.159.194.149")
    .trim()
    .trimEnd('/')

// 默认按地址协议决定是否允许明文 HTTP；仅测试环境（http://）自动放开，HTTPS 正式包自动禁止。
val allowCleartext = (project.findProperty("netsightAllowCleartext") as String?)?.toBoolean()
    ?: baseUrl.startsWith("http://")

// 可选：通过 -PnetsightKeystoreFile=... 等参数传入正式签名；未提供时内部测试包使用 debug 签名。
val keystoreFileProp = project.findProperty("netsightKeystoreFile") as String?
val keystorePasswordProp = project.findProperty("netsightKeystorePassword") as String?
val keystoreAliasProp = project.findProperty("netsightKeyAlias") as String?
val keyPasswordProp = project.findProperty("netsightKeyPassword") as String?

android {
    namespace = "com.netsight.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.netsight.mobile"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.0.2"

        buildConfigField("String", "BASE_URL", "\"$baseUrl\"")
        manifestPlaceholders["usesCleartextTraffic"] = allowCleartext.toString()
    }

    signingConfigs {
        if (!keystoreFileProp.isNullOrBlank() && !keystorePasswordProp.isNullOrBlank() && !keystoreAliasProp.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystoreFileProp)
                storePassword = keystorePasswordProp
                keyAlias = keystoreAliasProp
                keyPassword = keyPasswordProp ?: keystorePasswordProp
            }
        }
    }

    buildTypes {
        debug {
            manifestPlaceholders["usesCleartextTraffic"] = "true"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    testImplementation("junit:junit:4.13.2")
}