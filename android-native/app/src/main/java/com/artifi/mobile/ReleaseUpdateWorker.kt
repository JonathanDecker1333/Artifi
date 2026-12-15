package com.artifi.mobile

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class ReleaseUpdateWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        return try {
            val connection = URL(RELEASE_API).openConnection() as HttpURLConnection
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Artifi-Android-Update-Check")
            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                return if (responseCode >= 500) Result.retry() else Result.success()
            }
            val release = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            connection.disconnect()
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) return Result.success()

            val tag = release.optString("tag_name")
            val releaseUrl = release.optString("html_url")
            val latest = parseVersion(tag) ?: return Result.success()
            val current = parseVersion(currentVersion()) ?: return Result.success()
            val previousNotice = applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getString(LAST_NOTICE, "")
            if (compareVersions(latest, current) > 0 && tag != previousNotice) {
                notifyUpdate(tag, releaseUrl)
                applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                    .edit().putString(LAST_NOTICE, tag).apply()
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    @Suppress("DEPRECATION")
    private fun currentVersion(): String =
        applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).versionName ?: "0.0.0"

    private fun parseVersion(value: String): List<Int>? {
        val numbers = Regex("\\d+").findAll(value).mapNotNull { it.value.toIntOrNull() }.toList()
        return numbers.takeIf { it.isNotEmpty() }
    }

    private fun compareVersions(left: List<Int>, right: List<Int>): Int {
        for (index in 0 until maxOf(left.size, right.size)) {
            val a = left.getOrElse(index) { 0 }
            val b = right.getOrElse(index) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    private fun notifyUpdate(tag: String, releaseUrl: String) {
        if (Build.VERSION.SDK_INT >= 33 && applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Artifi updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openRelease = Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl))
        val pending = PendingIntent.getActivity(
            applicationContext, UPDATE_NOTIFICATION_ID, openRelease,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(applicationContext, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(applicationContext)
        }
        manager.notify(
            UPDATE_NOTIFICATION_ID,
            builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Artifi update available")
                .setContentText("Version $tag is ready. Tap to view release and install.")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
        )
    }

    companion object {
        private const val RELEASE_API = "https://api.github.com/repos/JonathanDecker1333/Artifi/releases/latest"
        private const val CHANNEL_ID = "artifi_updates"
        private const val UPDATE_NOTIFICATION_ID = 18
        private const val PREFERENCES = "artifi_updates"
        private const val LAST_NOTICE = "last_notified_release"
    }
}

object ReleaseUpdateScheduler {
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<ReleaseUpdateWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "artifi-release-check",
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
