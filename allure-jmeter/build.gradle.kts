description = "Allure JMeter Integration"

val jmeterVersion = "5.6.3"
val jmeterRuntime by configurations.creating {
    isCanBeConsumed = false
}

configurations.compileOnly { extendsFrom(jmeterRuntime) }
configurations.testImplementation { extendsFrom(jmeterRuntime) }

dependencies {
    api(project(":allure-java-commons"))
    jmeterRuntime("org.apache.jmeter:ApacheJMeter_core:$jmeterVersion")
    jmeterRuntime("org.apache.jmeter:ApacheJMeter_http:$jmeterVersion")
    implementation("org.slf4j:slf4j-api")

    testImplementation(project(":allure-java-commons-test"))
    testImplementation(project(":allure-junit-platform"))
    testImplementation("org.assertj:assertj-core")
    testImplementation("org.junit.jupiter:junit-jupiter-api")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar {
    manifest.attributes("Automatic-Module-Name" to "io.qameta.allure.jmeter")
}

tasks.test {
    useJUnitPlatform()
}

tasks.spotbugsMain {
    auxClassPaths.from(jmeterRuntime)
}
