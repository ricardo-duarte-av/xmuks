plugins {
    alias(libs.plugins.xmuks.android.library)
    alias(libs.plugins.xmuks.hilt)
}

android {
    namespace = "pt.aguiarvieira.xmuks.core.translate"
}

dependencies {
    implementation(libs.jsoup)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.language.id)
    implementation(libs.kotlinx.coroutines.play.services)
}
