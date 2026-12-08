package com.example.novaai.core

interface Provider {
    val name: String
    fun generate(prompt: String, system: String): String
}

class ProviderRegistry {
    private val map = LinkedHashMap<String, Provider>()
    fun register(p: Provider) { map[p.name] = p }
    fun get(name: String): Provider? = map[name]
}