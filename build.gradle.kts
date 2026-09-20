// Top-level build file. Versions pinned to what the Aliyun mirrors actually serve.
//
// AGP 9.0+ ships built-in Kotlin support, so 'org.jetbrains.kotlin.android' must NOT be applied
// (doing so fails configuration with a fatal diagnostic). Only the Compose compiler plugin is
// applied, in :app.
plugins {
    id("com.android.application") version "9.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
