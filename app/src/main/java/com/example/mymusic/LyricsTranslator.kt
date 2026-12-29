package com.example.mymusic

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Task
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

object TranslationSettings {
    fun enabled(context: Context) = settingsPrefs(context).getBoolean("translateLyrics", false)

    /** "en" or "tl" (Filipino). */
    fun target(context: Context) = settingsPrefs(context).getString("translateTo", "en") ?: "en"

    fun setTarget(context: Context, code: String) =
        settingsPrefs(context).edit().putString("translateTo", code).apply()

    fun label(code: String) = if (code == "tl") "Filipino" else "English"
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnSuccessListener { if (waiting.isActive) waiting.resume(it) }
    addOnFailureListener { if (waiting.isActive) waiting.resumeWithException(it) }
    addOnCanceledListener { waiting.cancel() }
}

/** Translates lyrics on the phone, one line at a time. Call [close] when done. */
class LyricsTranslator(private val target: String) {
    private val identifier = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.6f).build()
    )
    private val translators = mutableMapOf<String, Translator>() // by source language
    private val ready = mutableSetOf<String>()
    private val failed = mutableSetOf<String>()
    private val done = mutableMapOf<String, String>() // repeated chorus lines
    private var closed = false

    // Short lines are guessed wrong too often. Asian scripts need fewer letters
    private fun longEnough(line: String): Boolean {
        val letters = line.count { it.isLetter() }
        return if (line.any { it.code >= 0x0E00 }) letters >= 4
        else letters >= 10 && line.trim().split(Regex("\\s+")).size >= 3
    }

    /** Returns null when the line should stay as it is. Sets [needsInternet] if a model can't download. */
    suspend fun translate(line: String, needsInternet: () -> Unit): String? {
        if (closed || !longEnough(line)) return null
        done[line]?.let { return it }
        return try {
            var source = identifier.identifyLanguage(line).await()
            // "und" is uncertain and "-Latn" is romanized text such as romaji
            if (source == "und" || "-Latn" in source) return null
            if (source == "fil") source = TranslateLanguage.TAGALOG
            val language = TranslateLanguage.fromLanguageTag(source) ?: return null
            if (language == target || language in failed) return null
            val translator = translators.getOrPut(language) {
                Translation.getClient(
                    TranslatorOptions.Builder().setSourceLanguage(language).setTargetLanguage(target).build()
                )
            }
            if (language !in ready) {
                try {
                    // Downloads the model the first time (about 30 MB); offline afterwards
                    withTimeout(90_000) { translator.downloadModelIfNeeded().await() }
                    ready.add(language)
                } catch (e: Exception) {
                    failed.add(language)
                    needsInternet()
                    return null
                }
            }
            translator.translate(line).await().takeIf { !it.equals(line, ignoreCase = true) }
                ?.also { done[line] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun close() {
        closed = true
        identifier.close()
        translators.values.forEach { it.close() }
        translators.clear()
    }
}

@Composable
fun TranslationLanguageDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val current = TranslationSettings.target(context)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Translate lyrics to") },
        text = {
            Column {
                listOf("en", "tl").forEach { code ->
                    fun pick() {
                        TranslationSettings.setTarget(context, code)
                        onDismiss()
                    }
                    Row(Modifier.fillMaxWidth().clickable { pick() }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(code == current, onClick = { pick() })
                        Text(TranslationSettings.label(code))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}