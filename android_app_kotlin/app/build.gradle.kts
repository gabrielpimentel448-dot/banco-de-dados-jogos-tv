plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.dadosgames.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.dadosgames.app"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Opcional nativo (JNI): Zstd + LZ4 para máxima velocidade no Snapdragon 732G
    // implementation("com.github.luben:zstd-jni:1.5.6-3@aar")
    // implementation("org.lz4:lz4-java:1.8.0")
}
