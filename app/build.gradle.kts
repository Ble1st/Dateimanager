import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release-Signing wird NICHT im Repo abgelegt. Die Werte kommen wahlweise aus
// Umgebungsvariablen oder aus einer lokalen, nicht versionierten keystore.properties-Datei
// neben diesem build.gradle.kts. Fehlen sie, bricht das Paketieren des Release-Builds mit einer
// klaren Fehlermeldung ab – früher wurde still mit dem Debug-Key signiert, und ein so signiertes
// "Release" hätte entweder nicht als Update gepasst oder den Debug-Key zur echten Identität gemacht.
// Debug-Builds und Unit-Tests sind davon nicht betroffen.
val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun releaseSigningValue(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStorePath = releaseSigningValue("DATEIMANAGER_KEYSTORE_PATH")
val releaseStorePassword = releaseSigningValue("DATEIMANAGER_KEYSTORE_PASSWORD")
val releaseKeyAlias = releaseSigningValue("DATEIMANAGER_KEY_ALIAS")
val releaseKeyPassword = releaseSigningValue("DATEIMANAGER_KEY_PASSWORD")
val hasReleaseSigningSecrets = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "de.ble1st.dateimanager"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "de.ble1st.dateimanager"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (hasReleaseSigningSecrets) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            // Optionale Abhängigkeiten von commons-compress (zstd), die wir nie benutzen – ohne
            // die Regel bricht R8 den Release-Build mit "Missing class" ab.
            proguardFiles("proguard-rules.pro")
            if (hasReleaseSigningSecrets) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        // Für BuildConfig.DEBUG: FLAG_SECURE nur im Release (siehe MainActivity.applySecureWindow).
        buildConfig = true
    }
    testOptions {
        // android.util.Log & Co. sind in JVM-Unit-Tests nur Stubs; ohne diese Option würfen die
        // WebDAV-Server-Tests beim ersten Log-Aufruf "Method ... not mocked".
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Siehe Kommentar oben bei keystoreProperties: Release nie mit Debug-Key oder unsigniert ausliefern.
// Der doFirst-Block wird nur angehängt, wenn die Secrets fehlen, und greift selbst auf nichts aus dem
// Skript zu – sonst müsste der Configuration Cache das Skriptobjekt serialisieren (schlägt fehl).
if (!hasReleaseSigningSecrets) {
    tasks.configureEach {
        if (name == "packageRelease" || name == "bundleRelease") {
            doFirst {
                throw GradleException(
                    "Release-Signing fehlt: DATEIMANAGER_KEYSTORE_PATH/_PASSWORD, DATEIMANAGER_KEY_ALIAS/_PASSWORD " +
                        "als Umgebungsvariablen oder in app/keystore.properties setzen."
                )
            }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material3.adaptive)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.junrar)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

// Lizenzen: LICENSE und THIRD-PARTY-NOTICES.md aus dem Repo-Wurzelverzeichnis als
// App-Assets bereitstellen (eine einzige Quelle im Repo); der Lizenzbildschirm
// unter Einstellungen zeigt sie an.
val lizenzVerzeichnis = layout.buildDirectory.dir("generated/lizenzen")
val kopiereLizenzen = tasks.register<Copy>("kopiereLizenzen") {
    from(rootProject.rootDir) {
        include("LICENSE", "THIRD-PARTY-NOTICES.md")
    }
    into(lizenzVerzeichnis)
}

android {
    sourceSets.getByName("main") {
        assets.srcDir(lizenzVerzeichnis.get())
    }
}

tasks.named("preBuild") {
    dependsOn(kopiereLizenzen)
}
