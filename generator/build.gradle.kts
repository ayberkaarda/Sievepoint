plugins {
    // Only for packing: the program itself does without the framework.
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":schemas"))
    runtimeOnly("ch.qos.logback:logback-classic")
    // The jar cannot be unpacked into layers without it.
    runtimeOnly("org.springframework:spring-core")
}

springBoot {
    mainClass = "dev.sievepoint.generator.GeneratorApplication"
}

tasks.named<Jar>("jar") {
    enabled = false
}
