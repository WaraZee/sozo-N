package com.example.focusguardv2.monitoring

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

object AppPolicy {
    // Google Playの各公式掲載ページのidと一致。表示名や部分一致では判定しない。
    val musicPackages = linkedMapOf(
        "com.spotify.music" to "Spotify",
        "com.apple.android.music" to "Apple Music",
        "jp.linecorp.linemusic.android" to "LINE MUSIC"
    )

    // 開発者が実機の診断表示を確認して1つだけ指定する。ユーザー向けの追加機能は設けない。
    val designatedCalculatorPackage: String? = null

    fun exceptions(context: Context): Set<String> = buildSet {
        add(context.packageName)
        add("android")
        add("com.android.systemui")
        add("com.android.settings")
        add("com.android.permissioncontroller")
        add("com.google.android.permissioncontroller")
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeUnless { it == "android" }?.let { add(it) }
        // OEMの設定アプリも、その設定Intentを処理するパッケージだけ例外とする。
        context.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)
            ?.activityInfo?.packageName?.let { add(it) }
    }

    fun isAllowed(packageName: String, exceptions: Set<String>): Boolean =
        packageName in musicPackages || packageName == designatedCalculatorPackage || packageName in exceptions

    fun calculatorCandidates(context: Context): List<String> =
        context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR),
            PackageManager.MATCH_ALL
        ).map { "${it.loadLabel(context.packageManager)} : ${it.activityInfo.packageName}" }.distinct()
}
