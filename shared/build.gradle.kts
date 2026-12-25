import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.library)
}

// Every text Pistio shows or says lives in strings/<language>.json. This turns them into `Texts`, with a typed name
// for each ("Close" -> texts.close, "Hi {name}" -> texts.hi(name)), so a missing text or translation fails the build.
val generateTexts by tasks.registering {
    val source = layout.projectDirectory.dir("strings")
    val out = layout.buildDirectory.dir("generated/texts")
    inputs.dir(source)
    outputs.dir(out)
    doLast {
        val languages = listOf("en", "ro", "it", "pl", "fr", "de")
        @Suppress("UNCHECKED_CAST")
        val all = languages.associateWith { JsonSlurper().parse(source.file("$it.json").asFile, "UTF-8") as Map<String, Any> }
        val base = all.getValue("en")
        val slot = Regex("""\{(\w+)\}""")
        fun forms(v: Any): List<String> = if (v is Map<*, *>) v.values.map { it.toString() } else listOf(v.toString())
        // The names in a text, in the order they appear in English (then any only another language uses).
        fun names(key: String) = languages.flatMap { l -> forms(all.getValue(l).getValue(key)) }
            .flatMap { t -> slot.findAll(t).map { it.groupValues[1] } }.distinct()
        for (l in languages) {
            val texts = all.getValue(l)
            check(texts.keys == base.keys) { "strings/$l.json: missing ${base.keys - texts.keys}, not in en.json: ${texts.keys - base.keys}" }
            for ((key, v) in texts) {
                check(v is String || (v is Map<*, *> && "other" in v)) { "strings/$l.json: \"$key\" is a text, or its plural forms with at least \"other\"" }
                check((v is Map<*, *>) == (base.getValue(key) is Map<*, *>)) { "\"$key\" has plural forms in only some languages" }
            }
        }
        fun signature(key: String): String {
            val plural = base.getValue(key) is Map<*, *>
            val args = names(key).filter { !(plural && it == "n") }.map { "$it: Any" }
            return if (plural) "fun $key(${(listOf("n: Int") + args).joinToString()}): String"
                else if (args.isEmpty()) "val $key: String" else "fun $key(${args.joinToString()}): String"
        }
        fun literal(text: String): String {
            val b = StringBuilder("\"")
            var i = 0
            for (m in slot.findAll(text)) {
                b.append(escape(text.substring(i, m.range.first))).append("\${").append(m.groupValues[1]).append("}")
                i = m.range.last + 1
            }
            return b.append(escape(text.substring(i))).append("\"").toString()
        }
        val code = StringBuilder("// Generated from shared/strings by :shared:generateTexts. Edit the JSON files instead.\npackage app.pistio.core.i18n\n\n")
        code.append("/** Every text Pistio shows or says. */\ninterface Texts {\n")
        base.keys.forEach { code.append("    /** ${forms(base.getValue(it)).last().replace("*/", "* /").replace("\n", " ")} */\n    ${signature(it)}\n") }
        code.append("}\n")
        for (l in languages) {
            code.append("\ninternal object Texts${l.replaceFirstChar { it.uppercase() }} : Texts {\n")
            for ((key, v) in all.getValue(l)) {
                val value = if (v is Map<*, *>) v.entries.joinToString("; ", "when (Plural.$l(n)) { ", " }") { (form, t) ->
                    (if (form == "other") "else" else "\"$form\"") + " -> " + literal(t.toString()) } else literal(v.toString())
                code.append("    override ${signature(key)}${if (names(key).isEmpty() && v is String) " get()" else ""} = $value\n")
            }
            code.append("}\n")
        }
        out.get().asFile.resolve("Texts.kt").writeText(code.toString())
    }
}

fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\n", "\\n").replace("\t", "\\t")

kotlin {
    // Android app
    androidTarget {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    // Plain JVM: fast tests on any machine, and a future backend can reuse the same rules.
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    // iOS app (framework is built on macOS only)
    val xcf = XCFramework("Shared")
    listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlin.uuid.ExperimentalUuidApi")
            languageSettings.optIn("kotlin.io.encoding.ExperimentalEncodingApi")
            languageSettings.optIn("kotlin.experimental.ExperimentalObjCName")
        }
        commonMain {
            kotlin.srcDir(generateTexts)
        }
        commonMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
            api(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

android {
    namespace = "app.pistio.shared"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
