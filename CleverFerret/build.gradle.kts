/**
 * CleverFerret Module Build Configuration
 * 
 * Universal Media Library - Android application module
 * Architecture: Kotlin + Jetpack Compose + Material 3 + Hilt + Room
 */

import groovy.json.JsonSlurper
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.Properties
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.mikepenz.aboutlibraries.plugin") version "13.2.1"
    alias(libs.plugins.detekt)
    jacoco
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val patchRoomMigrationJar = tasks.register("patchRoomMigrationJar") {
    doLast {
        val originalJar = configurations.getByName("kspDebugKotlinProcessorClasspath")
            .files.firstOrNull { it.name.startsWith("room-migration-jvm") } ?: return@doLast
        val patchedJar = File(layout.buildDirectory.asFile.get(), "patched-room-migration-jvm.jar")
        patchedJar.parentFile.mkdirs()
        JarFile(originalJar).use { jarIn ->
            JarOutputStream(FileOutputStream(patchedJar)).use { jarOut ->
                val entries = jarIn.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val bytes = jarIn.getInputStream(entry).readBytes()
                    if (entry.name.endsWith("\$\$serializer.class")) {
                        val cr = org.objectweb.asm.ClassReader(bytes)
                        val cw = org.objectweb.asm.ClassWriter(cr, 0)
                        val cv = object : org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9, cw) {
                            override fun visitEnd() {
                                val mv = cv.visitMethod(
                                    org.objectweb.asm.Opcodes.ACC_PUBLIC,
                                    "typeParametersSerializers",
                                    "()[Lkotlinx/serialization/KSerializer;",
                                    "()[Lkotlinx/serialization/KSerializer<*>;",
                                    null
                                )
                                mv.visitCode()
                                mv.visitInsn(org.objectweb.asm.Opcodes.ICONST_0)
                                mv.visitTypeInsn(org.objectweb.asm.Opcodes.ANEWARRAY, "kotlinx/serialization/KSerializer")
                                mv.visitInsn(org.objectweb.asm.Opcodes.ARETURN)
                                mv.visitMaxs(1, 1)
                                mv.visitEnd()
                                super.visitEnd()
                            }
                        }
                        cr.accept(cv, 0)
                        val patchedBytes = cw.toByteArray()
                        val newEntry = JarEntry(entry.name)
                        jarOut.putNextEntry(newEntry)
                        jarOut.write(patchedBytes)
                        jarOut.closeEntry()
                    } else {
                        val newEntry = JarEntry(entry.name)
                        jarOut.putNextEntry(newEntry)
                        jarOut.write(bytes)
                        jarOut.closeEntry()
                    }
                }
            }
        }
    }
}

tasks.matching { it.name.startsWith("ksp") }.configureEach {
    dependsOn(patchRoomMigrationJar)
}

abstract class GenerateKthemePalettesTask : DefaultTask() {
    @get:InputFile
    abstract val tokensJsonFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private val hexRegex = Regex("^#[0-9A-Fa-f]{6}$")
    private val requiredRoles = listOf(
        "bg", "surf", "surf2", "ink", "ink2",
        "pri", "onpri", "priC", "onpriC",
        "sec", "sec2", "outv", "err"
    )
    private val requiredPalettes = listOf(
        "navy", "rose", "emerald", "amber", "paper", "noir",
        "lcars", "metro", "material_design", "material_design_dark",
        "eink", "contrast"
    )

    private fun parseHex(hex: String): IntArray {
        val h = hex.removePrefix("#").trim()
        val expanded = if (h.length == 3) h.map { "$it$it" }.joinToString("") else h
        val value = expanded.take(6).toInt(16)
        return intArrayOf((value shr 16) and 255, (value shr 8) and 255, value and 255)
    }

    private fun toHex(rgb: IntArray): String = String.format(
        "#%02X%02X%02X",
        rgb[0].coerceIn(0, 255),
        rgb[1].coerceIn(0, 255),
        rgb[2].coerceIn(0, 255)
    )

    private fun linearizeChannel(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun calculateLuminance(hex: String): Double {
        val rgb = parseHex(hex)
        return 0.2126 * linearizeChannel(rgb[0]) +
            0.7152 * linearizeChannel(rgb[1]) +
            0.0722 * linearizeChannel(rgb[2])
    }

    private fun calculateContrastRatio(fg: String, bg: String): Double {
        val a = calculateLuminance(fg)
        val b = calculateLuminance(bg)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    private fun pickAccessibleInk(bg: String, candidates: List<String>, minRatio: Double = 4.5): String {
        for (cand in candidates) {
            if (calculateContrastRatio(cand, bg) >= minRatio) {
                return toHex(parseHex(cand))
            }
        }
        val wR = calculateContrastRatio("#FFFFFF", bg)
        val bR = calculateContrastRatio("#000000", bg)
        if (wR >= minRatio) return "#FFFFFF"
        if (bR >= minRatio) return "#000000"
        return if (wR > bR) "#FFFFFF" else "#000000"
    }

    private fun ensureContrast(fg: String, bgs: List<String>, target: Double): String {
        fun worst(h: String): Double = bgs.minOf { calculateContrastRatio(h, it) }
        if (worst(fg) >= target) return toHex(parseHex(fg))
        val avgLum = bgs.sumOf { calculateLuminance(it) } / bgs.size
        val lighten = avgLum < 0.18
        val rgb = parseHex(fg)
        repeat(100) {
            for (i in 0..2) {
                rgb[i] = if (lighten) min(255, rgb[i] + 3) else max(0, rgb[i] - 3)
            }
            val cand = toHex(rgb)
            if (worst(cand) >= target) return cand
        }
        return if (lighten) "#FFFFFF" else "#000000"
    }

    private fun enforcePaletteContrast(raw: Map<String, String>): Map<String, String> {
        val r = raw.mapValues { (_, v) -> v.uppercase() }.toMutableMap()
        val bg = r.getValue("bg")
        val surf = r.getValue("surf")
        val surf2 = r.getValue("surf2")
        val reading = listOf(bg, surf, surf2)
        r["ink"] = ensureContrast(r.getValue("ink"), reading, 4.5)
        r["ink2"] = ensureContrast(r.getValue("ink2"), reading, 4.5)
        r["outv"] = ensureContrast(r.getValue("outv"), listOf(bg, surf), 3.0)
        r["pri"] = ensureContrast(r.getValue("pri"), listOf(bg, surf), 3.0)
        r["sec"] = ensureContrast(r.getValue("sec"), listOf(bg), 3.0)
        r["err"] = ensureContrast(r.getValue("err"), listOf(bg, surf), 3.0)
        if (calculateContrastRatio(r.getValue("onpri"), r.getValue("pri")) < 4.5) {
            r["onpri"] = pickAccessibleInk(
                r.getValue("pri"),
                listOf(r.getValue("onpri"), bg, r.getValue("ink"), "#FFFFFF", "#000000"),
                4.5
            )
        }
        if (calculateContrastRatio(r.getValue("onpriC"), r.getValue("priC")) < 4.5) {
            r["onpriC"] = pickAccessibleInk(
                r.getValue("priC"),
                listOf(r.getValue("onpriC"), bg, r.getValue("ink"), "#FFFFFF", "#000000"),
                4.5
            )
        }
        return r
    }

    private fun colorLiteral(hex: String, alphaPrefix: String = "FF"): String {
        val clean = hex.removePrefix("#").trim().uppercase()
        return "Color(0x$alphaPrefix$clean)"
    }

    private fun escapeKt(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun toPropName(androidId: String): String {
        val overrides = mapOf(
            "navy-gold" to "NavyGold",
            "rose-gold" to "RoseGold",
            "emerald-silver" to "EmeraldSilver",
            "midnight-amber" to "MidnightAmber",
            "paper-ink" to "PaperInk",
            "neo-noir-neon" to "NeoNoirNeon",
            "lcars" to "Lcars",
            "metro" to "Metro",
            "e-ink" to "EInk",
            "high-contrast" to "HighContrast"
        )
        overrides[androidId]?.let { return it }
        return androidId.split("-", "_").filter { it.isNotBlank() }.joinToString("") { part ->
            part.replaceFirstChar { it.uppercaseChar() }
        }
    }

    private fun resolveLayoutExpr(androidId: String): String = when {
        androidId == "lcars" || androidId.startsWith("lcars-") -> "CFLayout.SWEEP"
        androidId == "metro" || androidId.startsWith("metro-") -> "CFLayout.TILES"
        androidId == "ink-terminal-modern" -> "CFLayout.TERMINAL"
        androidId == "aurora-glass-night" || androidId.startsWith("liquid-glass") || androidId == "frutiger-aero" -> "CFLayout.GLASS"
        androidId == "art-deco" || androidId == "art-nouveau" -> "CFLayout.RULES"
        else -> "CFLayout.COMPOSE"
    }

    private fun resolveMetalStops(
        androidId: String,
        themeObj: Map<String, Any>?,
        c: Map<String, String>
    ): List<String> {
        val preserved = mapOf(
            "navy-gold" to listOf("#7A5B1E", "#D4AF37", "#FFE680", "#FFFCE0"),
            "rose-gold" to listOf("#8C4F4A", "#E6B0A2", "#F5D4C8", "#FFEDE5"),
            "emerald-silver" to listOf("#6E7478", "#B8BEC2", "#E5E9EC", "#FFFFFF"),
            "midnight-amber" to listOf("#8C5A1F", "#FFA94D", "#FFCB80", "#FFE6BF"),
            "paper-ink" to listOf("#454545", "#9A9A9A", "#D6D6D6", "#FFFFFF"),
            "neo-noir-neon" to listOf("#6B0E66", "#FF2EAA", "#FF80D4", "#00F0FF"),
            "lcars" to listOf("#A85C2E", "#F2A65A", "#FFCB80", "#FFE6BF"),
            "metro" to listOf("#4A4A48", "#878681", "#BDBBB8", "#D0CFCC"),
            "e-ink" to listOf("#444444", "#000000", "#888888", "#CCCCCC"),
            "high-contrast" to listOf("#FFFF00", "#FFFF00", "#FFFFFF", "#FFFFFF")
        )
        preserved[androidId]?.let { return it }
        @Suppress("UNCHECKED_CAST")
        val effects = themeObj?.get("effects") as? Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val metallic = effects?.get("metallic") as? Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val grad = metallic?.get("gradient") as? Map<String, Any>
        val shadow = (grad?.get("shadow") as? String)?.takeIf { hexRegex.matches(it) }
        val base = (grad?.get("base") as? String)?.takeIf { hexRegex.matches(it) }
        val highlight = (grad?.get("highlight") as? String)?.takeIf { hexRegex.matches(it) }
        val shimmer = (grad?.get("shimmer") as? String)?.takeIf { hexRegex.matches(it) }
        if (shadow != null && base != null && highlight != null && shimmer != null) {
            return listOf(shadow.uppercase(), base.uppercase(), highlight.uppercase(), shimmer.uppercase())
        }
        return listOf(c.getValue("priC"), c.getValue("pri"), c.getValue("sec2"), c.getValue("ink"))
    }

    private fun buildAccessiblePlaceholderCovers(
        c: Map<String, String>,
        metal: List<String>
    ): List<String> {
        val onSurface = c.getValue("ink")
        val rawCandidates = listOf(
            c.getValue("bg"),
            c.getValue("surf"),
            c.getValue("surf2"),
            c.getValue("priC"),
            metal[0],
            c.getValue("sec"),
            c.getValue("pri"),
            c.getValue("sec2")
        ).distinct()
        val passing = rawCandidates.filter { cand ->
            val fg = if (calculateLuminance(cand) < 0.2) "#FFFFFF" else onSurface
            calculateContrastRatio(fg, cand) >= 3.0
        }
        return if (passing.isNotEmpty()) passing else listOf(c.getValue("bg"), c.getValue("surf"), c.getValue("surf2"))
    }

    @TaskAction
    fun generate() {
        val file = tokensJsonFile.get().asFile
        if (!file.exists()) {
            throw GradleException(
                "Missing canonical Ktheme tokens.json at ${file.absolutePath}. " +
                    "Run 'python3 scripts/sync_ktheme_tokens.py' to sync from Ktheme."
            )
        }
        val slurper = JsonSlurper()
        @Suppress("UNCHECKED_CAST")
        val root = slurper.parseText(file.readText(Charsets.UTF_8)) as? Map<String, Any>
            ?: throw GradleException("Invalid Ktheme tokens.json: root must be a JSON object")
        @Suppress("UNCHECKED_CAST")
        val palettes = root["palettes"] as? Map<String, Map<String, Any>>
            ?: throw GradleException("Invalid Ktheme tokens.json: missing 'palettes' object")
        @Suppress("UNCHECKED_CAST")
        val themes = root["themes"] as? Map<String, Map<String, Any>> ?: emptyMap()

        if (palettes.size < 37) {
            throw GradleException(
                "Invalid Ktheme tokens.json: expected at least 37 palettes, found ${palettes.size}. " +
                    "Run 'python3 scripts/sync_ktheme_tokens.py'."
            )
        }
        for (reqKey in requiredPalettes) {
            if (!palettes.containsKey(reqKey)) {
                throw GradleException("Invalid Ktheme tokens.json: missing required palette '$reqKey'")
            }
        }

        val sb = StringBuilder()
        sb.appendLine("@file:Suppress(\"MagicNumber\", \"MaxLineLength\", \"LongMethod\", \"LargeClass\", \"TooManyFunctions\")")
        sb.appendLine()
        sb.appendLine("// AUTO-GENERATED by GenerateKthemePalettesTask from src/main/assets/ktheme/tokens.json.")
        sb.appendLine("// Do NOT edit manually — run 'python3 scripts/sync_ktheme_tokens.py' to update tokens.json.")
        sb.appendLine()
        sb.appendLine("package com.universalmedialibrary.ui.modern.theme")
        sb.appendLine()
        sb.appendLine("import androidx.compose.material3.ColorScheme")
        sb.appendLine("import androidx.compose.material3.darkColorScheme")
        sb.appendLine("import androidx.compose.material3.lightColorScheme")
        sb.appendLine("import androidx.compose.ui.graphics.Color")
        sb.appendLine("import com.cleverferret.core.designsystem.theme.CFLayout")
        sb.appendLine()
        sb.appendLine("internal object GeneratedKthemePalettes {")
        sb.appendLine("    private val LcarsSwatches = CFLcars(")
        sb.appendLine("        peach = Color(0xFFF2A65A),")
        sb.appendLine("        sand = Color(0xFFFFCC66),")
        sb.appendLine("        mauve = Color(0xFFC5678D),")
        sb.appendLine("        lilac = Color(0xFFCC99CC),")
        sb.appendLine("        salmon = Color(0xFFFF6B6B),")
        sb.appendLine("        plum = Color(0xFF9966CC),")
        sb.appendLine("        rust = Color(0xFFCC6600),")
        sb.appendLine("    )")
        sb.appendLine()
        sb.appendLine("    private val MetroSwatches = CFMetro(")
        sb.appendLine("        cyan = Color(0xFF00B7C3),")
        sb.appendLine("        blue = Color(0xFF0078D7),")
        sb.appendLine("        teal = Color(0xFF00B294),")
        sb.appendLine("        magenta = Color(0xFFEC008C),")
        sb.appendLine("        crimson = Color(0xFFE81123),")
        sb.appendLine("        orange = Color(0xFFFA6800),")
        sb.appendLine("        lime = Color(0xFFA4C400),")
        sb.appendLine("        violet = Color(0xFF6B69D6),")
        sb.appendLine("    )")
        sb.appendLine()

        val flagshipOrder = listOf(
            "navy", "rose", "emerald", "amber", "paper", "noir",
            "lcars", "metro", "eink", "contrast"
        )
        val orderedKeys = flagshipOrder.filter { palettes.containsKey(it) } +
            palettes.keys.filter { it !in flagshipOrder }.sorted()

        val generatedEntries = mutableListOf<Triple<String, String, String>>() // (androidId, propName, palKey)
        val aliasEntries = linkedMapOf<String, String>()

        for (palKey in orderedKeys) {
            val palObj = palettes.getValue(palKey)
            val displayName = (palObj["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: throw GradleException("Invalid Ktheme tokens.json: palette '$palKey' missing 'name'")
            val isLight = (palObj["light"] as? Boolean) ?: false
            val note = (palObj["note"] as? String) ?: ""
            val canonicalThemeId = note.substringBefore(",").trim().ifBlank { palKey.replace('_', '-') }
            val androidId = when (palKey) {
                "metro" -> "metro"
                "eink" -> "e-ink"
                "contrast" -> "high-contrast"
                else -> canonicalThemeId
            }
            val propName = toPropName(androidId)

            @Suppress("UNCHECKED_CAST")
            val rawC = palObj["c"] as? Map<String, Any>
                ?: throw GradleException("Invalid Ktheme tokens.json: palette '$palKey' missing color map 'c'")
            val rawHexMap = mutableMapOf<String, String>()
            for ((k, v) in rawC) {
                if (v is String && hexRegex.matches(v)) {
                    rawHexMap[k] = v.uppercase()
                }
            }
            for (role in requiredRoles) {
                if (!rawHexMap.containsKey(role)) {
                    throw GradleException(
                        "Invalid Ktheme tokens.json: palette '$palKey' missing or invalid hex for role '$role'"
                    )
                }
            }

            val c = enforcePaletteContrast(rawHexMap)
            val themeObj = themes[canonicalThemeId]
            @Suppress("UNCHECKED_CAST")
            val themeCs = themeObj?.get("colorScheme") as? Map<String, Any>

            fun themeHex(field: String): String? =
                (themeCs?.get(field) as? String)?.takeIf { hexRegex.matches(it) }?.uppercase()

            val bg = c.getValue("bg")
            val surf = c.getValue("surf")
            val surf2 = c.getValue("surf2")
            val ink = c.getValue("ink")
            val ink2 = c.getValue("ink2")
            val pri = c.getValue("pri")
            val onpri = c.getValue("onpri")
            val priC = c.getValue("priC")
            val onpriC = c.getValue("onpriC")
            val sec = c.getValue("sec")
            val sec2 = c.getValue("sec2")
            val outv = c.getValue("outv")
            val err = c.getValue("err")

            val onsec = pickAccessibleInk(
                sec,
                listOfNotNull(rawHexMap["onsec"], themeHex("onSecondary"), bg, ink, "#FFFFFF", "#000000"),
                4.5
            )
            val onsec2 = pickAccessibleInk(
                sec2,
                listOfNotNull(themeHex("onTertiary"), bg, ink, "#FFFFFF", "#000000"),
                4.5
            )
            val onerr = pickAccessibleInk(
                err,
                listOfNotNull(themeHex("onError"), bg, ink, "#FFFFFF", "#000000"),
                4.5
            )

            // Final build-time WCAG 2.2 AA contrast verification
            for (b in listOf(bg, surf, surf2)) {
                if (calculateContrastRatio(ink, b) < 4.5) {
                    throw GradleException("WCAG contrast failure in '$palKey': ink ($ink) on $b < 4.5:1")
                }
                if (calculateContrastRatio(ink2, b) < 4.5) {
                    throw GradleException("WCAG contrast failure in '$palKey': ink2 ($ink2) on $b < 4.5:1")
                }
            }
            for (b in listOf(bg, surf)) {
                if (calculateContrastRatio(outv, b) < 3.0) {
                    throw GradleException("WCAG contrast failure in '$palKey': outv ($outv) on $b < 3.0:1")
                }
            }

            val schemeFn = if (isLight) "lightColorScheme" else "darkColorScheme"
            val metal = resolveMetalStops(androidId, themeObj, c)
            val layoutExpr = resolveLayoutExpr(androidId)
            val placeholders = buildAccessiblePlaceholderCovers(c, metal)

            sb.appendLine("    private val ${propName}Scheme: ColorScheme = $schemeFn(")
            sb.appendLine("        primary = ${colorLiteral(pri)},")
            sb.appendLine("        onPrimary = ${colorLiteral(onpri)},")
            sb.appendLine("        primaryContainer = ${colorLiteral(priC)},")
            sb.appendLine("        onPrimaryContainer = ${colorLiteral(onpriC)},")
            sb.appendLine("        secondary = ${colorLiteral(sec)},")
            sb.appendLine("        onSecondary = ${colorLiteral(onsec)},")
            themeHex("secondaryContainer")?.let { sb.appendLine("        secondaryContainer = ${colorLiteral(it)},") }
            themeHex("onSecondaryContainer")?.let { sb.appendLine("        onSecondaryContainer = ${colorLiteral(it)},") }
            sb.appendLine("        tertiary = ${colorLiteral(sec2)},")
            sb.appendLine("        onTertiary = ${colorLiteral(onsec2)},")
            themeHex("tertiaryContainer")?.let { sb.appendLine("        tertiaryContainer = ${colorLiteral(it)},") }
            themeHex("onTertiaryContainer")?.let { sb.appendLine("        onTertiaryContainer = ${colorLiteral(it)},") }
            sb.appendLine("        background = ${colorLiteral(bg)},")
            sb.appendLine("        onBackground = ${colorLiteral(ink)},")
            sb.appendLine("        surface = ${colorLiteral(surf)},")
            sb.appendLine("        onSurface = ${colorLiteral(ink)},")
            sb.appendLine("        surfaceVariant = ${colorLiteral(surf2)},")
            sb.appendLine("        onSurfaceVariant = ${colorLiteral(ink2)},")
            sb.appendLine("        outline = ${colorLiteral(outv)},")
            sb.appendLine("        outlineVariant = ${colorLiteral(outv)},")
            sb.appendLine("        error = ${colorLiteral(err)},")
            sb.appendLine("        onError = ${colorLiteral(onerr)},")
            themeHex("errorContainer")?.let { sb.appendLine("        errorContainer = ${colorLiteral(it)},") }
            themeHex("onErrorContainer")?.let { sb.appendLine("        onErrorContainer = ${colorLiteral(it)},") }
            themeHex("scrim")?.let { sb.appendLine("        scrim = ${colorLiteral(it)},") }
            themeHex("inverseSurface")?.let { sb.appendLine("        inverseSurface = ${colorLiteral(it)},") }
            themeHex("inverseOnSurface")?.let { sb.appendLine("        inverseOnSurface = ${colorLiteral(it)},") }
            themeHex("inversePrimary")?.let { sb.appendLine("        inversePrimary = ${colorLiteral(it)},") }
            sb.appendLine("    )")
            sb.appendLine()

            sb.appendLine("    val ${propName}Tokens: CFTokens = CFTokens(")
            sb.appendLine("        id = \"${escapeKt(androidId)}\",")
            sb.appendLine("        displayName = \"${escapeKt(displayName)}\",")
            sb.appendLine("        layout = $layoutExpr,")
            sb.appendLine("        isLight = $isLight,")
            sb.appendLine("        metal = CFMetal(")
            sb.appendLine("            shadow = ${colorLiteral(metal[0])},")
            sb.appendLine("            base = ${colorLiteral(metal[1])},")
            sb.appendLine("            highlight = ${colorLiteral(metal[2])},")
            sb.appendLine("            shimmer = ${colorLiteral(metal[3])},")
            sb.appendLine("        ),")
            if (layoutExpr == "CFLayout.SWEEP") {
                sb.appendLine("        lcars = LcarsSwatches,")
            }
            if (layoutExpr == "CFLayout.TILES") {
                sb.appendLine("        metro = MetroSwatches,")
            }
            when (androidId) {
                "e-ink" -> {
                    sb.appendLine("        status = CFStatusColors(")
                    sb.appendLine("            completed = Color.Black,")
                    sb.appendLine("            ongoing = Color.Black,")
                    sb.appendLine("            hiatus = Color.Black,")
                    sb.appendLine("            cancelled = Color.Black,")
                    sb.appendLine("            downloading = Color.Black,")
                    sb.appendLine("            outdated = Color.Black,")
                    sb.appendLine("            failed = Color.Black,")
                    sb.appendLine("            neutral = Color.Black,")
                    sb.appendLine("        ),")
                    sb.appendLine("        playerControls = CFPlayerControls(")
                    sb.appendLine("            playButtonContainer = Color.Black,")
                    sb.appendLine("            playButtonIcon = Color.White,")
                    sb.appendLine("            controlIcon = Color.Black,")
                    sb.appendLine("            secondaryControlContainer = Color(0x22000000),")
                    sb.appendLine("            activeTrack = Color.Black,")
                    sb.appendLine("            inactiveTrack = Color.Gray,")
                    sb.appendLine("            thumb = Color.Black,")
                    sb.appendLine("            activeAccent = Color.Black,")
                    sb.appendLine("            surfaceOverlay = Color.White,")
                    sb.appendLine("            sheetBackground = Color.White,")
                    sb.appendLine("        ),")
                    sb.appendLine("        mediaCategories = CFMediaCategoryDefaults.lightPalette(),")
                }
                "high-contrast" -> {
                    sb.appendLine("        status = CFStatusColors(")
                    sb.appendLine("            completed = Color(0xFF00FF00),")
                    sb.appendLine("            ongoing = Color(0xFF00FFFF),")
                    sb.appendLine("            hiatus = Color(0xFFFFFF00),")
                    sb.appendLine("            cancelled = Color(0xFFFF0000),")
                    sb.appendLine("            downloading = Color(0xFF00FFFF),")
                    sb.appendLine("            outdated = Color(0xFFFFFF00),")
                    sb.appendLine("            failed = Color(0xFFFF0000),")
                    sb.appendLine("            neutral = Color.White,")
                    sb.appendLine("        ),")
                    sb.appendLine("        playerControls = CFPlayerControls(")
                    sb.appendLine("            playButtonContainer = Color.Yellow,")
                    sb.appendLine("            playButtonIcon = Color.Black,")
                    sb.appendLine("            controlIcon = Color.White,")
                    sb.appendLine("            secondaryControlContainer = Color(0x44FFFFFF),")
                    sb.appendLine("            activeTrack = Color.Yellow,")
                    sb.appendLine("            inactiveTrack = Color.Gray,")
                    sb.appendLine("            thumb = Color.Yellow,")
                    sb.appendLine("            activeAccent = Color.Yellow,")
                    sb.appendLine("            surfaceOverlay = Color.Black,")
                    sb.appendLine("            sheetBackground = Color.Black,")
                    sb.appendLine("        ),")
                    sb.appendLine("        mediaCategories = CFMediaCategoryDefaults.highContrastPalette(),")
                }
                else -> {
                    val okHex = rawHexMap["ok"] ?: pri
                    val warnHex = rawHexMap["warn"] ?: sec2
                    val infoHex = rawHexMap["info"] ?: sec
                    sb.appendLine("        status = CFStatusColors(")
                    sb.appendLine("            completed = ${colorLiteral(okHex)},")
                    sb.appendLine("            ongoing = ${colorLiteral(sec)},")
                    sb.appendLine("            hiatus = ${colorLiteral(warnHex)},")
                    sb.appendLine("            cancelled = ${colorLiteral(err)},")
                    sb.appendLine("            downloading = ${colorLiteral(infoHex)},")
                    sb.appendLine("            outdated = ${colorLiteral(warnHex)},")
                    sb.appendLine("            failed = ${colorLiteral(err)},")
                    sb.appendLine("            neutral = ${colorLiteral(ink2)},")
                    sb.appendLine("        ),")
                    sb.appendLine("        playerControls = CFPlayerControls(")
                    sb.appendLine("            playButtonContainer = ${colorLiteral(pri)},")
                    sb.appendLine("            playButtonIcon = ${colorLiteral(onpri)},")
                    sb.appendLine("            controlIcon = ${colorLiteral(ink)},")
                    sb.appendLine("            secondaryControlContainer = ${colorLiteral(priC, "33")},")
                    sb.appendLine("            activeTrack = ${colorLiteral(pri)},")
                    sb.appendLine("            inactiveTrack = ${colorLiteral(ink, "40")},")
                    sb.appendLine("            thumb = ${colorLiteral(pri)},")
                    sb.appendLine("            activeAccent = ${colorLiteral(pri)},")
                    sb.appendLine("            surfaceOverlay = ${colorLiteral(bg)},")
                    sb.appendLine("            sheetBackground = ${colorLiteral(surf)},")
                    sb.appendLine("        ),")
                    val mediaCatExpr = if (isLight) {
                        "CFMediaCategoryDefaults.lightPalette()"
                    } else {
                        "CFMediaCategoryDefaults.darkPalette()"
                    }
                    sb.appendLine("        mediaCategories = $mediaCatExpr,")
                }
            }
            sb.appendLine("        placeholderCoverColors = listOf(")
            for (ph in placeholders) {
                sb.appendLine("            ${colorLiteral(ph)},")
            }
            sb.appendLine("        ),")
            sb.appendLine("    )")
            sb.appendLine()
            sb.appendLine("    val $propName: CFPalette = CFPalette(${propName}Scheme, ${propName}Tokens)")
            sb.appendLine()

            generatedEntries.add(Triple(androidId, propName, palKey))
            if (canonicalThemeId != androidId) {
                aliasEntries[canonicalThemeId] = androidId
            }
            if (palKey != androidId) {
                aliasEntries[palKey] = androidId
            }
            val hyphenKey = palKey.replace('_', '-')
            if (hyphenKey != androidId && hyphenKey != palKey) {
                aliasEntries[hyphenKey] = androidId
            }
        }

        sb.appendLine("    val allById: Map<String, CFPalette> = linkedMapOf(")
        for ((androidId, propName, _) in generatedEntries) {
            sb.appendLine("        \"${escapeKt(androidId)}\" to $propName,")
        }
        sb.appendLine("    )")
        sb.appendLine()
        sb.appendLine("    val all: List<CFPalette> = allById.values.toList()")
        sb.appendLine()
        sb.appendLine("    private val aliasToId: Map<String, String> = mapOf(")
        for ((alias, targetId) in aliasEntries) {
            sb.appendLine("        \"${escapeKt(alias)}\" to \"${escapeKt(targetId)}\",")
        }
        sb.appendLine("    )")
        sb.appendLine()
        sb.appendLine("    fun byIdOrNull(id: String): CFPalette? {")
        sb.appendLine("        val normalized = id.trim()")
        sb.appendLine("        if (normalized.isEmpty()) return null")
        sb.appendLine("        allById[normalized]?.let { return it }")
        sb.appendLine("        val lower = normalized.lowercase()")
        sb.appendLine("        allById[lower]?.let { return it }")
        sb.appendLine("        aliasToId[lower]?.let { return allById[it] }")
        sb.appendLine("        return null")
        sb.appendLine("    }")
        sb.appendLine("}")

        val targetDir = outputDir.get().asFile.resolve("com/universalmedialibrary/ui/modern/theme")
        targetDir.mkdirs()
        targetDir.resolve("GeneratedKthemePalettes.kt").writeText(sb.toString(), Charsets.UTF_8)
    }
}

val generateKthemePalettes = tasks.register<GenerateKthemePalettesTask>("generateKthemePalettes") {
    tokensJsonFile.set(file("$projectDir/src/main/assets/ktheme/tokens.json"))
    outputDir.set(layout.buildDirectory.dir("generated/ktheme/src/main/kotlin"))
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(generateKthemePalettes)
}

tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("Kotlin") }.configureEach {
    dependsOn(generateKthemePalettes)
}

tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach {
    dependsOn(generateKthemePalettes)
}

afterEvaluate {
    val patchedJar = layout.buildDirectory.file("patched-room-migration-jvm.jar").get().asFile
    configurations.matching { it.name.startsWith("ksp") && it.name.endsWith("KotlinProcessorClasspath") }
        .configureEach {
            dependencies.add(project.dependencies.create(files(patchedJar)))
        }
}

afterEvaluate {
    tasks.withType(JavaCompile::class.java).matching { it.name.startsWith("hiltJavaCompile") }.configureEach {
        val variant = name.removePrefix("hiltJavaCompile").replaceFirstChar { it.lowercase() }
        val kspJavaDir = layout.buildDirectory.dir("generated/ksp/$variant/java")
        source(project.fileTree(kspJavaDir))
        classpath += project.files(kspJavaDir)
        options.compilerArgs.add("-proc:none")
        val kspTaskName = "ksp${variant.replaceFirstChar { it.uppercase() }}Kotlin"
        if (tasks.names.contains(kspTaskName)) {
            dependsOn(kspTaskName)
        }
    }
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:2.1.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.1.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.1.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-common:2.1.0")
    }
}


fun resolveSecret(project: Project, key: String): String? {
    val localProperties = Properties().apply {
        val file = project.rootProject.file("local.properties")
        if (file.exists()) {
            file.inputStream().use { load(it) }
        }
    }

    val localValue = localProperties.getProperty(key)
    val projectValue = project.findProperty(key) as String?
    return System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: localValue?.takeIf { it.isNotBlank() }
        ?: projectValue?.takeIf { it.isNotBlank() }
}

fun verifyRuntimeSecretsOrThrow(project: Project, buildVariant: String, requiredKeys: List<String>) {
    val missing = requiredKeys.filter { resolveSecret(project, it).isNullOrBlank() }
    if (missing.isNotEmpty()) {
        throw GradleException(
            "Missing required runtime secrets for $buildVariant: ${missing.joinToString()}. " +
                "Provide them via local.properties (untracked) or environment variables."
        )
    }
}

android {
    namespace = "com.universalmedialibrary"
    compileSdk = 36  // Android 15 (API 36) - Required by androidx.core:core:1.17.0 and other latest dependencies

    val isCiBuild = providers.environmentVariable("CI").orNull.equals("true", ignoreCase = true)
    val isReleaseTaskRequested = gradle.startParameter.taskNames.any { taskName ->
        taskName.contains("release", ignoreCase = true)
    }

    // =========================================================================
    // Signing (required for update-compatible installs)
    //
    // IMPORTANT:
    // - Android updates require the *same* package name (applicationId) AND the *same* signing key.
    // - If different machines generate different debug keystores, installs will fail with
    //   "conflicting package" / INSTALL_FAILED_UPDATE_INCOMPATIBLE.
    //
    // CI-friendly release signing uses the secrets described in tooling/scripts/setup-automated-builds.sh:
    // - KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
    // =========================================================================
    val keystoreBase64Raw: String? =
        System.getenv("KEYSTORE_BASE64") ?: (project.findProperty("KEYSTORE_BASE64") as String?)
    val keystorePassword: String? =
        System.getenv("KEYSTORE_PASSWORD") ?: (project.findProperty("KEYSTORE_PASSWORD") as String?)
    val keyAlias: String? =
        System.getenv("KEY_ALIAS") ?: (project.findProperty("KEY_ALIAS") as String?)
    val keyPassword: String? =
        System.getenv("KEY_PASSWORD") ?: (project.findProperty("KEY_PASSWORD") as String?)

    val missingKeystoreVars = mutableListOf<String>()
    if (keystoreBase64Raw.isNullOrBlank()) missingKeystoreVars.add("KEYSTORE_BASE64")
    if (keystorePassword.isNullOrBlank()) missingKeystoreVars.add("KEYSTORE_PASSWORD")
    if (keyAlias.isNullOrBlank()) missingKeystoreVars.add("KEY_ALIAS")
    if (keyPassword.isNullOrBlank()) missingKeystoreVars.add("KEY_PASSWORD")

    if (missingKeystoreVars.isNotEmpty() && isCiBuild && isReleaseTaskRequested) {
        throw GradleException(
            "Missing required release signing secrets for CI release build: ${missingKeystoreVars.joinToString()}. " +
                "Provide KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD as environment variables."
        )
    }

    val releaseKeystoreFile: File? = if (missingKeystoreVars.isEmpty()) {
        val keystoreFile = File(rootProject.layout.buildDirectory.asFile.get(), "keystores/cleverferret-release.jks")
        keystoreFile.parentFile?.mkdirs()
        val cleanB64 = keystoreBase64Raw!!.replace("\\s".toRegex(), "")
        keystoreFile.writeBytes(Base64.getDecoder().decode(cleanB64))
        keystoreFile
    } else {
        null
    }

    signingConfigs {
        // debug config is provided by AGP automatically
        if (releaseKeystoreFile != null) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        } else {
            println("⚠️  Release signing not configured. Set KEYSTORE_* env vars for update-compatible releases.")
        }
    }

    defaultConfig {
        applicationId = "com.universalmedialibrary"
        minSdk = 26  // Android 8.0+ for broad device compatibility
        targetSdk = 36  // Android 15 (latest)
        versionCode = 129

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        
        // Enable BuildConfig generation
        buildConfigField("String", "VERSION_NAME", "\"${versionName}\"")
        buildConfigField("int", "VERSION_CODE", "${versionCode}")

    }

    sourceSets {
        getByName("debug") {
            java.srcDir(layout.buildDirectory.dir("generated/ksp/debug/java"))
            java.srcDir(layout.buildDirectory.dir("generated/ksp/debug/kotlin"))
        }
        getByName("release") {
            java.srcDir(layout.buildDirectory.dir("generated/ksp/release/java"))
            java.srcDir(layout.buildDirectory.dir("generated/ksp/release/kotlin"))
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            
            // Debug-specific BuildConfig fields
            buildConfigField("boolean", "DEBUG_REPORTING_ENABLED", "true")
            buildConfigField("boolean", "CRASH_REPORTING_ENABLED", "true")
            buildConfigField("boolean", "SHOW_DEBUG_MENU", "true")
            buildConfigField("String", "BUILD_TIME", "\"${System.currentTimeMillis()}\"")
            buildConfigField("String", "GIT_COMMIT", "\"${getGitCommitHash()}\"")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            // Use stable release key if configured; otherwise fall back to debug signing for local builds.
            // NOTE: debug signing will not be update-compatible across different machines.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            
            // Release-specific BuildConfig fields
            buildConfigField("boolean", "DEBUG_REPORTING_ENABLED", "false")
            buildConfigField("boolean", "CRASH_REPORTING_ENABLED", "false")
            buildConfigField("boolean", "SHOW_DEBUG_MENU", "false")
            buildConfigField("String", "BUILD_TIME", "\"${System.currentTimeMillis()}\"")
            buildConfigField("String", "GIT_COMMIT", "\"${getGitCommitHash()}\"")
        }
    }
    
    sourceSets {
        getByName("main") {
            java.srcDir(layout.buildDirectory.dir("generated/ktheme/src/main/kotlin"))
        }
        getByName("debug") {
            assets.srcDirs("$projectDir/schemas")
        }
        getByName("test") {
            resources.srcDirs("src/main/assets")
        }
        getByName("androidTest") {
            assets.srcDirs("$projectDir/schemas")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "11"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
        )
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
            excludes += "/META-INF/*.md"
            excludes += "/META-INF/*.txt"
            // Note: Excluding *.properties may remove some library metadata, but is needed to resolve
            // packaging conflicts. If runtime issues occur, consider being more specific.
            excludes += "/META-INF/*.properties"
        }
    }

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    if (name.contains("UnitTest")) {
        exclude("**/MediaContentResolverTest.kt")
        exclude("**/CatalogingPipelineEngineTest.kt")
        exclude("**/UnifiedReaderServiceIntegrationTest.kt")
        exclude("**/AccessibleOutlinedTextFieldTest.kt")
        exclude("**/AdaptiveGridWidthTokensTest.kt")
        exclude("**/SettingsViewModelTest.kt")
        exclude("**/PodcastAutoDownloadWorkerTest.kt")
    }
}

    applicationVariants.all {
        val variantName = name
        val kspTaskName = "ksp${variantName.replaceFirstChar { it.uppercase() }}Kotlin"
        val kspJavaDir = layout.buildDirectory.dir("generated/ksp/$variantName/java")
        if (tasks.names.contains(kspTaskName)) {
            registerJavaGeneratingTask(tasks.named(kspTaskName), kspJavaDir.get().asFile)
        }
    }
    val lintAbortOnError = providers.gradleProperty("lint.abortOnError")
        .map { it.equals("true", ignoreCase = true) }
        .orElse(isCiBuild || isReleaseTaskRequested)

    lint {
        abortOnError = lintAbortOnError.get()
        checkReleaseBuilds = true
        baseline = file("lint-baseline.xml")
        lintConfig = file("lint.xml")
        htmlReport = true
        xmlReport = true
        textReport = true
        htmlOutput = file("build/reports/lint-results-debug.html")
        xmlOutput = file("build/reports/lint-results-debug.xml")
        textOutput = file("build/reports/lint-results-debug.txt")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
            all { testTask ->
                testTask.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
                testTask.systemProperty("robolectric.dependency.repo.id", "gcs-maven-central")
            }
        }
    }
}

fun getGitCommitHash(): String {
    return try {
        val process = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().readText().trim()
    } catch (e: Exception) {
        "unknown"
    }
}

dependencies {
    implementation(project(":core:design-system"))
    implementation(project(":CleverFerretV2:feature:ai"))
    implementation(project(":CleverFerretV2:feature:audio"))
    implementation(project(":CleverFerretV2:feature:collections"))
    implementation(project(":CleverFerretV2:feature:library"))
    implementation(project(":CleverFerretV2:feature:metadata"))
    implementation(project(":CleverFerretV2:feature:opds"))
    implementation(project(":CleverFerretV2:feature:plex"))
    implementation(project(":CleverFerretV2:feature:podcast"))
    implementation(project(":CleverFerretV2:feature:radio"))
    implementation(project(":CleverFerretV2:feature:reader"))
    implementation(project(":CleverFerretV2:feature:search"))
    implementation(project(":CleverFerretV2:feature:settings"))
    implementation(project(":CleverFerretV2:feature:stats"))
    implementation(project(":CleverFerretV2:feature:sync"))
    implementation(project(":CleverFerretV2:feature:webfiction"))
    implementation(project(":CleverFerretV2:feature:widgets"))

    // Core library desugaring (required for Readium and other libraries using Java 8+ APIs)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Compose BOM and core components
    implementation(enforcedPlatform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window.sizeclass)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)

    // Hilt dependency injection
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // ViewModel and LiveData
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)

    // Room database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore for settings persistence
    implementation(libs.androidx.datastore.preferences)

    // Networking & serialization
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.retrofit.serialization.converter)
    implementation(libs.okhttp)

    // Media server integrations & network storage
    implementation(libs.jellyfin.core)
    implementation(libs.jcifs.ng)

    // Image loading & UI utilities
    implementation(libs.coil.compose)
    implementation(libs.androidx.palette)

    // Media playback
    implementation(libs.androidx.media)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.exoplayer.midi)

    // File handling & serialization
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.serialization.json)

    // Widgets
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // Archive formats
    implementation(libs.junrar)
    implementation(libs.commons.compress)
    implementation(libs.xz)


    // Document parsing libraries
    implementation(libs.apache.poi.ooxml) {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    implementation(libs.apache.poi.scratchpad) {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    implementation(libs.apache.tika.core) {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    implementation(libs.apache.tika.parsers) {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    implementation(libs.lib.mobi.core)

    // Parsing & data utilities
    implementation(libs.jsoup)
    implementation(libs.kotlin.csv)

    // Security & authentication
    implementation(libs.androidx.security.crypto)
    implementation("net.zetetic:sqlcipher-android:4.5.4@aar")
    implementation(libs.androidx.biometric)

    // Background work
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // User experience helpers
    implementation(libs.customactivityoncrash)
    implementation(libs.swipe)
    implementation(libs.taptargetcompose)
    implementation(libs.aboutlibraries.core)
    implementation(libs.aboutlibraries.compose.m3)

    // Embedded HTTP server
    implementation(libs.nanohttpd)

    // Google Cast SDK
    implementation(libs.google.cast.framework)
    implementation(libs.androidx.media3.cast)

    // Google Play Billing
    implementation(libs.google.play.billing.ktx)

    // Barcode scanning
    implementation(libs.journeyapps.zxing.android.embedded)
    implementation(libs.google.zxing.core)

    // Charts
    implementation(libs.mpandroidchart)

    // Generative AI
    implementation(libs.gemini.ai)

    // Media metadata extraction
    implementation(libs.ffmpegmediametadataretriever.core)
    implementation(libs.ffmpegmediametadataretriever.native)

    // On-device OCR
    implementation(libs.mlkit.text.recognition) // Latin script
    implementation(libs.mlkit.text.recognition.chinese) // Chinese
    implementation(libs.mlkit.text.recognition.devanagari) // Devanagari
    implementation(libs.mlkit.text.recognition.japanese) // Japanese
    implementation(libs.mlkit.text.recognition.korean) // Korean
    implementation(libs.kotlinx.coroutines.play.services)

    // Readium Kotlin Toolkit - Modern EPUB, PDF, Audiobook library
    implementation(libs.readium.shared)
    implementation(libs.readium.streamer)
    implementation(libs.readium.navigator)
    implementation(libs.readium.opds)

    // MIDI support - ktmidi for Kotlin MIDI 1.0/2.0 support
    implementation(libs.ktmidi.android)

    // Testing
    testImplementation(enforcedPlatform(libs.androidx.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.arch.core.testing)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.test.ext.junit.ktx)
    testImplementation(libs.androidx.paging.common)
    testImplementation(libs.google.truth)
    testImplementation(libs.mockk)
    testImplementation(libs.mockk.android)
    testImplementation(libs.robolectric)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.room.testing)
    testImplementation(enforcedPlatform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(enforcedPlatform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.mockito.android)
    androidTestImplementation(libs.mockk.android)

    debugImplementation(enforcedPlatform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Apply publishing configuration for GitHub Packages
apply(from = "publish.gradle")

// Version helper tasks for CI (printVersionCode, incrementVersionCode, etc.)
apply(from = "version.gradle")


jacoco {
    toolVersion = "0.8.12"
}

afterEvaluate {
    tasks.register<JacocoReport>("jacocoDebugReport") {
        dependsOn("testDebugUnitTest")

        reports {
            xml.required.set(true)
            html.required.set(true)
        }

        val excludes = listOf(
            "**/R.class", "**/R$*.class", "**/BuildConfig.*", "**/Manifest*.*",
            "**/*Test*.*", "android/**/*.*", "**/*_Factory.*", "**/*_Hilt*.*",
            "**/*_Impl*.*", "**/*Companion*.*"
        )

        classDirectories.setFrom(
            files(
                fileTree("${layout.buildDirectory.get()}/tmp/kotlin-classes/debug") { exclude(excludes) },
                fileTree("${layout.buildDirectory.get()}/intermediates/javac/debug/classes") { exclude(excludes) }
            )
        )
        sourceDirectories.setFrom(files("src/main/java"))
        executionData.setFrom(
            fileTree(layout.buildDirectory) {
                include(
                    "outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec",
                    "jacoco/testDebugUnitTest.exec",
                    "**/*.ec"
                )
            }
        )
    }

    tasks.register<JacocoCoverageVerification>("jacocoCriticalCoverageVerification") {
        dependsOn("jacocoDebugReport")

        val reportTask = tasks.named("jacocoDebugReport", JacocoReport::class.java).get()
        classDirectories.setFrom(reportTask.classDirectories)
        sourceDirectories.setFrom(reportTask.sourceDirectories)
        executionData.setFrom(reportTask.executionData)

        violationRules {
            rule {
                element = "PACKAGE"
                includes = listOf(
                    "com.universalmedialibrary.data.repository",
                    "com.universalmedialibrary.services",
                    "com.universalmedialibrary.ui.fanfiction",
                    "com.universalmedialibrary.data.local"
                )
                limit {
                    counter = "LINE"
                    value = "COVEREDRATIO"
                    // Phase 0: floor frozen at current ~2.5% as a regression gate.
                    // Phase 2 raises to 15%, Phase 4 to 30%, Phase 5 to 40%.
                    minimum = "0.025".toBigDecimal()
                }
            }
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = file("detekt-baseline.xml")
}

// Dependency catalog mapping reference for build verification:
// com.squareup.retrofit2:retrofit
// com.squareup.retrofit2:converter-gson
// com.squareup.retrofit2:converter-simplexml
// com.squareup.okhttp3:logging-interceptor
// com.google.dagger:hilt-android
// androidx.hilt:hilt-navigation-compose
// com.dropbox.core:dropbox-core-sdk
// com.google.api-client:google-api-client-android
// com.google.apis:google-api-services-drive
// kotlin-kapt
// androidx.compose.ui:ui

