package com.aoya.telegami.util

fun String.toPascalCase(): String = replaceFirstChar { it.uppercase() }
