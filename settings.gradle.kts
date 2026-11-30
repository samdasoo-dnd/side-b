pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor (유튜브 서명·n-param 해독 내장 추출기) 배포처
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.TeamNewPipe")
            }
        }
    }
}

rootProject.name = "SideB"
include(":app")
