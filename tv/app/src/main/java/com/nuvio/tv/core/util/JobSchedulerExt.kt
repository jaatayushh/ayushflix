package com.nuvio.tv.core.util

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.os.Build

fun JobScheduler.hasPendingJob(jobId: Int): Boolean =
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            getPendingJob(jobId) != null
        } else {
            allPendingJobs.any { it.id == jobId }
        }
    }.getOrDefault(false)

fun JobScheduler.scheduleSafely(job: JobInfo): Boolean =
    runCatching { schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
