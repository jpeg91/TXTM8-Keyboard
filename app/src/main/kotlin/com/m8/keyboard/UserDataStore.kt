// app/src/main/kotlin/com/m8/keyboard/UserDataStore.kt
package com.m8.keyboard

import android.content.Context
import java.io.File
import predictive.PredictiveEngine

/** Saves and restores what the engine has learned (boosted words, added words, word pairs). */
class UserDataStore(context: Context) {
    private val file = File(context.filesDir, "user_data.tsv")
    private val tmp = File(context.filesDir, "user_data.tsv.tmp")

    fun load(engine: PredictiveEngine) {
        if (!file.exists()) return
        try {
            file.bufferedReader(Charsets.UTF_8).useLines { engine.importUserData(it) }
        } catch (e: Exception) {
            // A damaged file just means starting fresh.
        }
    }

    fun save(engine: PredictiveEngine) = write(engine.exportUserData())

    /**
     * Writes already-exported data ([PredictiveEngine.exportUserData]) to the file. The keyboard exports on the main
     * thread (the engine is not thread-safe) and calls this on its background thread, so the disk write never holds up typing.
     */
    fun write(text: String) {
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            // Best effort: losing one save is not worth crashing the keyboard.
        }
    }

    fun clear() {
        file.delete()
        tmp.delete()
    }
}
