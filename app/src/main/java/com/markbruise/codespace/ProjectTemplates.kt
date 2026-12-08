package com.markbruise.codespace

data class ProjectTemplate(
    val id: String,
    val title: String,
    val description: String,
    val language: String,
    val files: Map<String, String>,
) {
    init {
        require(id.matches(Regex("[a-z][a-z0-9-]{0,39}")))
        require(title.isNotBlank())
        require(files.keys.none(String::isBlank))
    }
}

object BuiltInProjectTemplates {
    val all: List<ProjectTemplate> = listOf(
        ProjectTemplate("empty", "Empty Project", "Start with an empty workspace.", "Other", emptyMap()),
        ProjectTemplate(
            "android",
            "Android Project",
            "A Compose Android application skeleton.",
            "Kotlin",
            mapOf(
                "settings.gradle.kts" to
                    """pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "AndroidProject"
include(":app")
""",
                "build.gradle.kts" to
                    """plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}
""",
                "app/build.gradle.kts" to
                    """plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.androidproject"
    compileSdk = 35
    defaultConfig { applicationId = "com.example.androidproject"; minSdk = 23; targetSdk = 35 }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
}
""",
                "app/src/main/AndroidManifest.xml" to
                    """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:theme="@android:style/Theme.Material.Light.NoActionBar" android:label="Android Project">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
        </activity>
    </application>
</manifest>
""",
                "app/src/main/java/com/example/androidproject/MainActivity.kt" to
                    """package com.example.androidproject

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Text("Hello, Android!") } }
    }
}
""",
            ),
        ),
        ProjectTemplate(
            "kotlin",
            "Kotlin Project",
            "A runnable Kotlin/JVM source layout.",
            "Kotlin",
            mapOf(
                "settings.gradle.kts" to """rootProject.name = "KotlinProject"
""",
                "build.gradle.kts" to
                    """plugins {
    kotlin("jvm") version "2.0.21"
}

repositories { mavenCentral() }
""",
                "src/main/kotlin/Main.kt" to
                    """fun main() {
    println("Hello from Kotlin")
}
""",
            ),
        ),
        ProjectTemplate(
            "java",
            "Java Project",
            "A runnable Java source layout.",
            "Java",
            mapOf(
                "settings.gradle.kts" to """rootProject.name = "JavaProject"
""",
                "build.gradle.kts" to
                    """plugins {
    java
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }
""",
                "src/main/java/Main.java" to
                    """public class Main {
    public static void main(String[] args) {
        System.out.println("Hello from Java");
    }
}
""",
            ),
        ),
        ProjectTemplate(
            "python",
            "Python Project",
            "A small Python application with project metadata.",
            "Python",
            mapOf(
                "pyproject.toml" to
                    """[project]
name = "python-project"
version = "0.1.0"
requires-python = ">=3.9"
""",
                "main.py" to
                    """def main():
    print("Hello from Python")


if __name__ == "__main__":
    main()
""",
            ),
        ),
        ProjectTemplate(
            "web",
            "Web Project",
            "A static HTML, CSS, and JavaScript application.",
            "HTML/CSS/JavaScript",
            mapOf(
                "index.html" to
                    """<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Web Project</title>
  <link rel="stylesheet" href="styles.css">
</head>
<body>
  <main><h1>Hello, Web</h1><p id="status">Your project is ready.</p></main>
  <script src="app.js"></script>
</body>
</html>
""",
                "styles.css" to
                    """body { font-family: system-ui, sans-serif; margin: 2rem; }
main { max-width: 48rem; margin: 10vh auto; }
""",
                "app.js" to
                    """document.querySelector("#status").textContent = "JavaScript is running.";
""",
            ),
        ),
    )

    fun find(id: String): ProjectTemplate? = all.firstOrNull { it.id == id }
}

class ProjectTemplateRegistry(
    initialTemplates: List<ProjectTemplate> = BuiltInProjectTemplates.all,
) {
    private val builtInTemplates = linkedMapOf<String, ProjectTemplate>()
    private val remoteTemplates = linkedMapOf<String, ProjectTemplate>()

    init {
        initialTemplates.forEach { template ->
            require(!builtInTemplates.containsKey(template.id)) {
                "A project template with id '${template.id}' is already registered."
            }
            builtInTemplates[template.id] = template
        }
    }

    fun all(): List<ProjectTemplate> = builtInTemplates.values.toList() + remoteTemplates.values.toList()

    fun find(id: String): ProjectTemplate? = remoteTemplates[id] ?: builtInTemplates[id]

    fun register(template: ProjectTemplate) {
        require(template.id !in builtInTemplates && !remoteTemplates.containsKey(template.id)) {
            "A project template with id '${template.id}' is already registered."
        }
        remoteTemplates[template.id] = template
    }

    fun replaceRemoteTemplates(templates: List<ProjectTemplate>) {
        require(templates.all { it.id.startsWith("remote-") }) {
            "Remote project templates must use the remote- identifier prefix."
        }
        require(templates.map { it.id }.distinct().size == templates.size) {
            "Remote project template identifiers must be unique."
        }
        remoteTemplates.clear()
        templates.forEach { remoteTemplates[it.id] = it }
    }
}
