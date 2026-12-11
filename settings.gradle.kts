pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    if (System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)) {
      maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    if (System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)) {
      maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
    }
    mavenCentral()
  }
}

rootProject.name = "Codevean"

include(":app")
