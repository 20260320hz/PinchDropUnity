pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = ""
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = ""
        }
    }
}

rootProject.name = "PinchDrop"

include(":app")
include(":unityLibrary")
project(":unityLibrary").projectDir = file("../Builds/Android/unityLibrary")
gradle.beforeProject {
    val props = java.util.Properties()
    rootProject.file("../Builds/Android/gradle.properties").inputStream().use { props.load(it) }
    props.stringPropertyNames().filter { it.startsWith("unity") }.forEach {
        extensions.extraProperties.set(it, props.getProperty(it))
    }
}

