rootProject.name = "traccar_client_sdk"

val localTraccarSdk = file("../..")
if (file("../../core/build.gradle.kts").exists()) {
    includeBuild(localTraccarSdk.path) {
        dependencySubstitution {
            substitute(module("org.traccar:traccar-client-sdk")).using(project(":core"))
        }
    }
}
