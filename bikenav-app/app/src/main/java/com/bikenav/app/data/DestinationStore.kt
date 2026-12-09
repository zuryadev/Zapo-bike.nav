package com.bikenav.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class DestinationStore(context: Context) {
    private val prefs = context.getSharedPreferences("bikenav", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val key = "destinations"

    fun load(): MutableList<Destination> {
        val json = prefs.getString(key, null) ?: return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<Destination>>() {}.type
            gson.fromJson<MutableList<Destination>>(json, type) ?: mutableListOf()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(list: List<Destination>) {
        prefs.edit().putString(key, gson.toJson(list)).apply()
    }

    fun add(dest: Destination) {
        val list = load()
        list.removeAll { it.name.equals(dest.name, ignoreCase = true) }
        list.add(0, dest)
        save(list)
    }

    fun remove(name: String) {
        val list = load()
        list.removeAll { it.name == name }
        save(list)
    }

    fun getHost(): String = prefs.getString("host", "192.168.4.1:81") ?: "192.168.4.1:81"
    fun setHost(host: String) { prefs.edit().putString("host", host.trim()).apply() }
    fun getOffline(): Boolean = prefs.getBoolean("offline", true)
    fun setOffline(v: Boolean) { prefs.edit().putBoolean("offline", v).apply() }
}

