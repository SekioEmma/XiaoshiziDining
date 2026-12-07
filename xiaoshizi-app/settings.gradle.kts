pluginManagement {
    val officialReposOnly = providers.gradleProperty("officialReposOnly").orNull == "true"

    repositories {
        if (!officialReposOnly) {
            maven("https://maven.aliyun.com/repository/gradle-plugin")
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/central")
            maven("https://maven.aliyun.com/repository/public")
        }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    val officialReposOnly = providers.gradleProperty("officialReposOnly").orNull == "true"

    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (!officialReposOnly) {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/central")
            maven("https://maven.aliyun.com/repository/public")
        }
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "XiaoshiziDining"

include(
    ":core:designsystem",
    ":core:plugin-api",
    ":core:plugin-ui",
    ":core:plugin-runtime",
    ":core:xiaoshizi-auth",
    ":feature:foodreview",
)

project(":core").projectDir = file("../core")
project(":feature").projectDir = file("../feature")
project(":core:designsystem").projectDir = file("../core/designsystem")
project(":core:plugin-api").projectDir = file("../core/plugin-api")
project(":core:plugin-ui").projectDir = file("../core/plugin-ui")
project(":core:plugin-runtime").projectDir = file("../core/plugin-runtime")
project(":core:xiaoshizi-auth").projectDir = file("../core/xiaoshizi-auth")
project(":feature:foodreview").projectDir = file("../feature/foodreview")
