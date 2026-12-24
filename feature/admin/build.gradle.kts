plugins {
    id("aphrodite.android.library")
    id("aphrodite.android.library.compose")
    id("aphrodite.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    buildFeatures {
        buildConfig = false
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:adaptive"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:llm"))
    implementation(project(":core:security"))
    implementation(project(":feature:auth"))

    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
