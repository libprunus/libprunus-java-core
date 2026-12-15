tasks.register("test") {
    dependsOn(":build-guard-foundation:test")
}
