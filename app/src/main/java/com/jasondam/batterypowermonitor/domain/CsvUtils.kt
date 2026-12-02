package com.jasondam.batterypowermonitor.domain

// Escape chuỗi tự do trong CSV theo RFC 4180 (nhân đôi dấu ").
fun csvEsc(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""
