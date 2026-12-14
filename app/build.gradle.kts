plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Version = CI-Laufnummer, damit Release-Tag v1.0.N und versionCode N zusammenpassen
val run = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 0
val repo = System.getenv("GITHUB_REPOSITORY") ?: "ClaudeHoeni/SoundClaude"

android {
    namespace = "de.soundclaude"
    compileSdk = 35
    defaultConfig {
        applicationId = "de.soundclaude"
        minSdk = 26
        // 34: Android 15 erzwingt sonst Edge-to-Edge, dann liegen Buttons unter den Systemleisten
        targetSdk = 34
        versionCode = maxOf(run, 1)
        versionName = "1.0.$run"
        buildConfigField("String", "REPO", "\"$repo\"")
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        // shortcut: Key liegt im Repo; wer ihn hat, kann "Updates" signieren -> bei Bedarf in GitHub-Secrets verschieben
        create("fixed") {
            storeFile = file("release.keystore")
            storePassword = "soundclaude"
            keyAlias = "sc"
            keyPassword = "soundclaude"
        }
    }
    buildTypes {
        // fester Key, sonst lehnt Android jedes Update ab (Signatur muss gleich bleiben)
        getByName("debug") { signingConfig = signingConfigs.getByName("fixed") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Android-org.json ist in Unit-Tests nur ein Stub
    testImplementation("org.json:json:20240303")
}
