plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // Faqat sinov uchun; ilovaga kirmaydi.
    testImplementation("junit:junit:4.13.2")
}
