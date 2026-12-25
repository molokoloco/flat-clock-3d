import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "fr.julienweb.horloge"
    compileSdk = 36

    defaultConfig {
        applicationId = "fr.julienweb.horloge"
        minSdk = 31 // trotteuse d'AnalogClock (hand_second) : Android 12
        targetSdk = 36 // Google Play : API 36 exigée des nouvelles applis et des mises à jour depuis le 31/08/2026
        versionCode = 18
        versionName = "3.4"
        // Date de la construction (jj/mm/aa), affichée avec la version en bas de l'écran des réglages.
        val buildDate = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yy"))
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")
    }

    // Clé release hors git : signing/keystore.properties (storeFile, storePassword, keyAlias, keyPassword).
    val signingProps = rootProject.file("signing/keystore.properties")
    if (signingProps.exists()) {
        val p = Properties().apply { signingProps.inputStream().use { load(it) } }
        signingConfigs {
            create("release") {
                storeFile = rootProject.file("signing/" + p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signingProps.exists()) signingConfig = signingConfigs.getByName("release")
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
        buildConfig = true // BuildConfig.VERSION_NAME, affiché en bas de l'écran des réglages
    }
    lint {
        // AnalogClock est marqué obsolète mais reste la seule horloge à trotteuse animée par le système en RemoteViews.
        disable += "Deprecated"
    }
}
