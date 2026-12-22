plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.espitman.sdm"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.espitman.sdm"
        minSdk = 26
        targetSdk = 35
        versionCode = 89
        versionName = "0.2.87"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    buildTypes {
        debug {
            if (providers.gradleProperty("sdmStress").orNull == "true") applicationIdSuffix = ".stress"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions.jvmTarget = "17"

    buildFeatures.compose = true
    composeOptions.kotlinCompilerExtensionVersion = "1.5.14"

    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
}

dependencies {
    val ktorVersion = "2.3.13"
    implementation("io.ktor:ktor-server-cio-jvm:$ktorVersion")
    val torrentVersion = "2.0.12.9"
    implementation("com.frostwire:jlibtorrent:$torrentVersion")
    listOf("arm", "arm64", "x86", "x86_64").forEach { abi ->
        implementation("com.frostwire:jlibtorrent-android-$abi:$torrentVersion")
    }
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}

// Ship only reviewed extension sources, with no build scripts, keys or developer profiles.
val companionAssets = layout.buildDirectory.dir("generated/chromeCompanionAssets")
android.sourceSets["main"].assets.srcDir(companionAssets)
val companionPackage = tasks.register<Zip>("packageSdmChromium") {
    from(rootProject.file("companion/shared")) { include("*.js", "*.html", "*.css", "icon*.png") }
    from(rootProject.file("companion/chromium")) { include("manifest.json") }
    archiveFileName.set("chromium.zip")
    destinationDirectory.set(companionAssets.map { it.dir("companion") })
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
tasks.named("preBuild") { dependsOn(companionPackage) }

val licenseAssets = layout.buildDirectory.dir("generated/licenseAssets")
android.sourceSets["main"].assets.srcDir(licenseAssets)
val packageLicenses = tasks.register<Sync>("packageLicenses") {
    from(rootProject.file("LICENSE"), rootProject.file("NOTICE"))
    into(licenseAssets.map { it.dir("licenses") })
}
tasks.named("preBuild") { dependsOn(packageLicenses) }
