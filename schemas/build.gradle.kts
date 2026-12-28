import net.ltgt.gradle.errorprone.errorprone
import org.apache.avro.SchemaParser
import org.apache.avro.compiler.specific.SpecificCompiler
import org.apache.avro.generic.GenericData

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("org.apache.avro:avro-compiler:${libs.versions.avro.get()}")
    }
}

plugins {
    `java-library`
}

dependencies {
    api(project(":domain"))
    api(libs.avro)
    api(libs.avro.serializer) {
        // It asks for a build of its maker. The one of Apache is the same for what is used here.
        exclude(group = "org.apache.kafka", module = "kafka-clients")
    }
    api("org.apache.kafka:kafka-clients")
    // The Kafka clients and the client of the registry ask for versions with known holes.
    constraints {
        api(libs.guava)
        api(libs.lz4)
        api(libs.snappy)
    }
}

// What is in the topics, written as Avro schemas. Java classes are made from them and not committed.
val generateAvro by tasks.registering {
    val source = layout.projectDirectory.dir("src/main/avro")
    val target = layout.buildDirectory.dir("generated/avro")
    inputs.dir(source)
    outputs.dir(target)
    doLast {
        target.get().asFile.deleteRecursively()
        val parser = SchemaParser()
        // Later files use the types of earlier ones, so their names begin with a number.
        source.asFileTree.files.filter { it.extension == "avsc" }.sorted().forEach { parser.parse(it) }
        SpecificCompiler(parser.parsedNamedSchemas).apply {
            setStringType(GenericData.StringType.String)
            setFieldVisibility(SpecificCompiler.FieldVisibility.PRIVATE)
            isCreateSetters = false
            setOutputCharacterEncoding("UTF-8")
            compileToDestination(null, target.get().asFile)
        }
    }
}

sourceSets.main {
    java.srcDir(generateAvro)
}

tasks.withType<JavaCompile>().configureEach {
    // Nobody changes the generated classes, so nobody reads warnings about them.
    options.compilerArgs.remove("-Xlint:all,-processing,-serial,-classfile")
    options.errorprone.excludedPaths = ".*/build/generated/.*"
}
