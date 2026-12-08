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
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

val build_dependency_floors = mapOf(
    "com.google.guava:guava" to ("33.7.2" to "33.7.2-jre"),
    "com.squareup.okio:okio" to ("3.4.0" to "3.17.0"),
    "com.squareup.wire:wire-runtime" to ("6.4.5" to "6.4.7"),
    "org.apache.commons:commons-lang3" to ("3.18.0" to "3.18.0"),
    "org.apache.httpcomponents:httpclient" to ("4.5.13" to "4.5.14"),
    "org.bitbucket.b_c:jose4j" to ("0.9.6" to "0.9.6"),
    "org.bouncycastle:bc-jdk18on-bom" to ("1.85" to "1.87"),
    "org.bouncycastle:bcprov-jdk18on" to ("1.85" to "1.87"),
    "org.bouncycastle:bcpkix-jdk18on" to ("1.85" to "1.87"),
    "org.bouncycastle:bcutil-jdk18on" to ("1.85" to "1.87"),
    "org.jdom:jdom2" to ("2.0.6.1" to "2.0.6.1"),
    "org.jetbrains.kotlin:kotlin-gradle-plugin" to ("2.4.20" to "2.4.21"),
)

val plain_version = Regex("""\d+(\.\d+)*(-[A-Za-z0-9.]+)?""")

fun version_parts(version: String): List<Int> =
    version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

fun version_below(version: String, floor: String): Boolean {
    val left = version_parts(version)
    val right = version_parts(floor)
    for (index in 0 until maxOf(left.size, right.size)) {
        val a = left.getOrElse(index) { 0 }
        val b = right.getOrElse(index) { 0 }
        if (a != b) return a < b
    }
    return false
}

fun raise_build_dependency_floor(details: DependencyResolveDetails) {
    val requested = details.requested
    val requested_version = requested.version ?: return
    val (floor, target) = build_dependency_floors["${requested.group}:${requested.name}"] ?: return
    if (!plain_version.matches(requested_version) || !version_below(requested_version, floor)) return
    val suffix = requested_version.substringAfter('-', "")
    details.useVersion(if (suffix.isEmpty()) target else "${target.substringBefore('-')}-$suffix")
    details.because("raise build tool dependency floor")
}

gradle.allprojects {
    buildscript.configurations.configureEach {
        resolutionStrategy.eachDependency { raise_build_dependency_floor(this) }
    }
    configurations.configureEach {
        resolutionStrategy.eachDependency { raise_build_dependency_floor(this) }
    }
}

rootProject.name = "Aster-Android"

include(":app")
include(":core-crypto")
include(":core-api")
include(":core-design")
include(":core-storage")

val is_fdroid_build = startParameter.projectProperties.containsKey("fdroid") ||
    startParameter.taskNames.any { it.contains("fdroid", ignoreCase = true) }

if (!is_fdroid_build) {
    include(":baselineprofile")
}
