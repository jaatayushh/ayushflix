package com.cncverse.stremiobridge.repo

import android.content.Context

private const val PREFS_NAME = "cnc_repos"
private const val KEY_REPO_URLS = "repo_urls"
private const val SEPARATOR = "|||"

const val DEFAULT_REPO_URL =
    "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/builds/plugins.json"

private val LEGACY_DEAD_REPO_URLS = setOf(
    "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Bridge/main/repo.json",
    "https://raw.githubusercontent.com/jaatayushh/ayushflix-extention/main/repo.json",
)

fun loadRepoUrls(): List<String> {
    val prefs = AndroidContextHolder.appContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val raw = prefs.getString(KEY_REPO_URLS, null) ?: return emptyList()
    val filtered = raw.split(SEPARATOR)
        .map { it.trim() }
        .filter { it.isNotBlank() && it !in LEGACY_DEAD_REPO_URLS }
    return if (filtered.isEmpty()) emptyList() else filtered
}

fun saveRepoUrls(urls: List<String>) {
    val prefs = AndroidContextHolder.appContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    prefs.edit().putString(KEY_REPO_URLS, urls.joinToString(SEPARATOR)).apply()
}

private const val EXT_PREFS_NAME = "cnc_ext_settings"

fun loadExtensionSettings(): Map<String, String> {
    val prefs = AndroidContextHolder.appContext
        .getSharedPreferences(EXT_PREFS_NAME, Context.MODE_PRIVATE)
    val map = mutableMapOf<String, String>()
    prefs.all.forEach { (key, value) ->
        if (value is String) map[key] = value
    }
    return map
}

fun saveExtensionSettings(settings: Map<String, String>) {
    val prefs = AndroidContextHolder.appContext
        .getSharedPreferences(EXT_PREFS_NAME, Context.MODE_PRIVATE)
    val editor = prefs.edit()
    editor.clear()
    settings.forEach { (key, value) ->
        editor.putString(key, value)
    }
    editor.apply()
}
