package com.matzuka.app.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process

object ProcessIdentity {
    fun name(context: Context): String {
        if (Build.VERSION.SDK_INT >= 28) return Application.getProcessName()
        val pid = Process.myPid()
        return context.getSystemService(ActivityManager::class.java)
            ?.runningAppProcesses
            ?.firstOrNull { it.pid == pid }
            ?.processName
            ?: context.packageName
    }

    fun tag(context: Context): String {
        val name = name(context)
        return when {
            name == context.packageName -> "protection"
            ':' in name -> name.substringAfterLast(':')
            else -> name.substringAfterLast('.')
        }.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
    }

    fun isProtectionProcess(context: Context): Boolean = name(context) == context.packageName
    fun isUiProcess(context: Context): Boolean = name(context).endsWith(":ui")
}
