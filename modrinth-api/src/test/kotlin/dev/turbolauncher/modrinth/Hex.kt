package dev.turbolauncher.modrinth
fun ByteArray.toHexForTests() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
