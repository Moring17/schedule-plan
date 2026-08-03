buildscript {
    val agp_version by extra("8.7.0")
    val agp_version1 by extra("8.9.0")
    val agp_version2 by extra("8.9.0")
    val agp_version3 by extra("8.9.3")
    val agp_version4 by extra("8.13.2")
}
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    id("com.google.dagger.hilt.android") version "2.51.1" apply false
    id("com.google.devtools.ksp") version "1.9.24-1.0.20" apply false
}
