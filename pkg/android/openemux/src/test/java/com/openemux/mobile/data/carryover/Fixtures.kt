package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Rom
import java.io.File
import java.util.TimeZone

internal val UTC: TimeZone = TimeZone.getTimeZone("UTC")

internal fun file(path: String, text: String) = SourceFile(path, text.length.toLong()) { text.byteInputStream() }

internal fun rom(console: Console, name: String) = Rom("${console.id}/$name", console, File("/roms/${console.id}/$name"), name.substringBeforeLast('.'))
