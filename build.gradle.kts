plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
}

// Un dossier synchronisé (Drive, Dropbox) verrouille build/ pendant la synchro et casse Gradle (« Unable to delete directory »).
// `build.root` dans local.properties (non versionné)
// envoie alors les builds ailleurs ; sans cette clé, build/ reste à sa place habituelle.
val buildRoot: String? = rootProject.file("local.properties").takeIf { it.exists() }?.let { f ->
    java.util.Properties().apply { f.inputStream().use { load(it) } }.getProperty("build.root")
}
if (buildRoot != null) {
    allprojects {
        layout.buildDirectory.set(file("$buildRoot/${project.name}"))
    }
}
