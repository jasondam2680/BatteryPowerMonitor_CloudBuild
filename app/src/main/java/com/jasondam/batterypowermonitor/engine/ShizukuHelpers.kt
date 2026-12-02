package com.jasondam.batterypowermonitor.engine

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import com.jasondam.batterypowermonitor.domain.ShizukuState
import com.jasondam.batterypowermonitor.domain.ShizukuStatus

// Đoạn mã do anh Jason cung cấp (09/11) — kiểm tra Shizuku đã cài đặt bằng cách
// tra cứu quyền API_V23 trong PackageManager. Cách này vẫn work khi Shizuku bị
// hide: tính năng Hide đổi tên package (vd. moe.shizuku.privileged.api.x7k9p)
// nên mọi cách kiểm tra dựa trên tên package gốc đều báo "không cài đặt"; còn
// bảng đăng ký quyền thì vẫn biết package nào đã khai báo quyền này, dù tên
// package đã đổi. (ShizukuProvider.PERMISSION = "moe.shizuku.manager.permission.API_V23".)
private fun Context.shizukuPermission() =
    runCatching {
        packageManager.getPermissionInfo(ShizukuProvider.PERMISSION, 0)
    }.getOrNull()

fun Context.isShizukuInstalled() =
    shizukuPermission() != null

fun Context.getShizukuPackageName() =
    shizukuPermission()?.packageName

/** Trạng thái Shizuku (v3.6): phân biệt "chưa cài" với "đã cài nhưng server chưa chạy". */
