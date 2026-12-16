package com.friends.chessassistant

import android.content.Context
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File

class StockfishEngine(private val ctx: Context) {
    private var proc: Process? = null
    private var out: BufferedWriter? = null
    private var inp: BufferedReader? = null

    private fun send(s: String) {
        out?.write(s + "\n")
        out?.flush()
    }

    private fun waitFor(prefix: String): String? {
        val r = inp ?: return null
        while (true) {
            val line = r.readLine() ?: return null
            if (line.startsWith(prefix)) return line
        }
    }

    @Synchronized
    fun ensureStarted(): Boolean {
        if (proc?.isAlive == true) return true
        return try {
            val exe = File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so")
            if (!exe.exists()) return false
            exe.setExecutable(true)
            val p = ProcessBuilder(exe.absolutePath).redirectErrorStream(true).start()
            proc = p
            out = p.outputStream.bufferedWriter()
            inp = p.inputStream.bufferedReader()
            send("uci")
            if (waitFor("uciok") == null) return false
            send("setoption name Threads value 2")
            send("setoption name Hash value 32")
            send("isready")
            waitFor("readyok") != null
        } catch (e: Exception) {
            false
        }
    }

    /** accuracy 0..100. 100 = full strength, lower = weaker (UCI_Elo 1320..3190). */
    @Synchronized
    fun bestMove(fen: String, accuracy: Int): String? {
        if (!ensureStarted()) return null
        return try {
            if (accuracy >= 100) {
                send("setoption name UCI_LimitStrength value false")
            } else {
                val elo = 1320 + (accuracy / 100f * (3190 - 1320)).toInt()
                send("setoption name UCI_LimitStrength value true")
                send("setoption name UCI_Elo value $elo")
            }
            send("ucinewgame")
            send("isready")
            waitFor("readyok")
            send("position fen $fen")
            send("go movetime ${if (accuracy >= 100) 1200 else 700}")
            val line = waitFor("bestmove") ?: return null
            line.split(" ").getOrNull(1)?.takeIf { it != "(none)" }
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    fun stop() {
        try { send("quit") } catch (e: Exception) { }
        proc?.destroy()
        proc = null
    }
}
