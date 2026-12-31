// Same toolchain as MarkOut: AGP 9.5.3 compiles Kotlin itself, so there is no
// org.jetbrains.kotlin.android plugin; Kotlin compiler plugins are applied directly. It brings
// Kotlin 2.2.10 for that; naming a newer one here is how it is told to use that instead.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
        // What the Android Gradle plugin and Kotlin's bring along, raised to the newest: they ask for older
        // ones, some for years. None of it is in the app, which comes out the same with or without this.
        // Not here, because it can't be: what Gradle itself holds at its own version (kotlin-stdlib,
        // kotlin-reflect, org.jetbrains:annotations). The JAXB libraries stay on their last 2.3, since
        // the Android build tools use them by the names they had before 3.0.
        // docs/BUILDING.md says how to look these up.
        constraints {
            classpath("com.google.ai.edge.litert:litert-metadata:2.5.0")
            classpath("com.google.auto.value:auto-value-annotations:1.11.1")
            classpath("com.google.code.gson:gson:2.15.0")
            classpath("com.google.crypto.tink:tink:1.24.0")
            classpath("com.google.dagger:dagger:2.61")
            classpath("com.google.errorprone:error_prone_annotations:2.54.0")
            classpath("com.google.flatbuffers:flatbuffers-java:25.2.10")
            classpath("com.google.guava:failureaccess:1.0.3")
            classpath("com.google.guava:guava:33.8.0-jre")
            classpath("com.google.j2objc:j2objc-annotations:3.1")
            classpath("com.google.jimfs:jimfs:1.3.2")
            classpath("com.google.protobuf:protobuf-java:4.37.1")
            classpath("com.google.protobuf:protobuf-java-util:4.37.1")
            classpath("com.squareup:javawriter:2.5.1")
            classpath("com.sun.istack:istack-commons-runtime:3.0.12")
            classpath("commons-codec:commons-codec:1.23.0")
            classpath("commons-io:commons-io:2.22.0")
            classpath("commons-logging:commons-logging:1.4.0")
            classpath("jakarta.xml.bind:jakarta.xml.bind-api:2.3.3")
            classpath("net.java.dev.jna:jna:5.19.1")
            classpath("net.java.dev.jna:jna-platform:5.19.1")
            classpath("net.sf.jopt-simple:jopt-simple:5.0.4")
            classpath("org.apache.commons:commons-compress:1.28.0")
            classpath("org.apache.commons:commons-lang3:3.22.0")
            classpath("org.apache.httpcomponents:httpmime:4.5.14")
            classpath("org.bitbucket.b_c:jose4j:0.9.7")
            classpath("org.bouncycastle:bcpkix-jdk18on:1.87")
            classpath("org.bouncycastle:bcprov-jdk18on:1.87")
            classpath("org.bouncycastle:bcutil-jdk18on:1.87")
            classpath("org.checkerframework:checker-qual:4.5.0")
            classpath("org.glassfish.jaxb:jaxb-runtime:2.3.9")
            classpath("org.glassfish.jaxb:txw2:2.3.9")
            classpath("org.jdom:jdom2:2.0.6.1")
            classpath("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            classpath("org.ow2.asm:asm:9.11.1")
            classpath("org.ow2.asm:asm-analysis:9.11.1")
            classpath("org.ow2.asm:asm-commons:9.11.1")
            classpath("org.ow2.asm:asm-tree:9.11.1")
            classpath("org.ow2.asm:asm-util:9.11.1")
            classpath("org.slf4j:slf4j-api:2.0.20")
            classpath("org.tensorflow:tensorflow-lite-metadata:0.5.0")
        }
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
}
