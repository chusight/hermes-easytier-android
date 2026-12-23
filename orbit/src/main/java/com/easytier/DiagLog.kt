package com.easytier

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 轻量运行日志：写入 SharedPreferences，界面上可直接查看，便于远程排查。 */
object DiagLog {
    private const val PREFS = "hermes"
    private const val KEY = "diag_log"
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun add(ctx: Context, msg: String) {
        try {
            val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val prev = sp.getString(KEY, "") ?: ""
            val line = fmt.format(Date()) + " " + msg
            val merged = (prev + "\n" + line).trim().lines().takeLast(80).joinToString("\n")
            sp.edit().putString(KEY, merged).apply()
        } catch (t: Throwable) {
        }
    }

    fun get(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
