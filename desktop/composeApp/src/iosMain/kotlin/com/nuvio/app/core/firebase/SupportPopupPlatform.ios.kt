package com.nuvio.app.core.firebase

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

internal actual object SupportPopupPlatform {
    private const val KEY_LAUNCH_COUNT = "ayushflix_support_launch_count"
    private const val KEY_DONOR_SUPPRESSED = "ayushflix_support_donor_suppressed"

    actual fun getAndIncrementLaunchCount(): Int {
        val defaults = NSUserDefaults.standardUserDefaults
        val next = defaults.integerForKey(KEY_LAUNCH_COUNT).toInt() + 1
        defaults.setInteger(next.toLong(), forKey = KEY_LAUNCH_COUNT)
        return next
    }

    actual fun isDonorSuppressedLocally(): Boolean =
        NSUserDefaults.standardUserDefaults.boolForKey(KEY_DONOR_SUPPRESSED)

    actual fun setDonorSuppressedLocally(value: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(value, forKey = KEY_DONOR_SUPPRESSED)
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun shareAppInvite(title: String, text: String): Boolean {
        return runCatching {
            val topController = findTopViewController()
            if (topController == null) {
                UIPasteboard.generalPasteboard.string = text
                return true
            }
            val activityVc = UIActivityViewController(
                activityItems = listOf(text),
                applicationActivities = null,
            )
            activityVc.popoverPresentationController?.let { popover ->
                val view = topController.view
                popover.sourceView = view
                popover.sourceRect = CGRectMake(0.0, 0.0, 1.0, 1.0)
            }
            topController.presentViewController(activityVc, animated = true, completion = null)
            true
        }.getOrElse {
            UIPasteboard.generalPasteboard.string = text
            true
        }
    }

    private fun findTopViewController(): UIViewController? {
        @Suppress("DEPRECATION")
        var controller = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return null
        while (controller.presentedViewController != null) {
            controller = controller.presentedViewController ?: break
        }
        return controller
    }

    actual fun readAnnouncementState(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey("ayushflix_admin_ann_state_json")

    actual fun writeAnnouncementState(value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = "ayushflix_admin_ann_state_json")
    }

    actual fun platformKey(): String = "ios"
}
