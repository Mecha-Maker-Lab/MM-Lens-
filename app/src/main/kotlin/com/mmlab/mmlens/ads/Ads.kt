package com.mmlab.mmlens.ads

import android.app.Activity
import android.content.Context
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.mmlab.mmlens.BuildConfig

/** إعلان بيني عند العودة بعد مشاركة PDF، وإعلان مكافأة يختاره المستخدم. لا إعلان فوق الكاميرا. */
class Ads(private val context: Context) {
    private val consent: ConsentInformation by lazy { UserMessagingPlatform.getConsentInformation(context) }
    private var ready: InterstitialAd? = null
    private var started = false

    val privacyRequired get() = consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun privacyForm(activity: Activity) = UserMessagingPlatform.showPrivacyOptionsForm(activity) { }

    /** نموذج الموافقة أولًا حيث يلزم قانونيًا، ثم تهيئة الإعلانات. يُستدعى من شاشة التقارير لا من الكاميرا. */
    fun prepare(activity: Activity) {
        consent.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { load() }
        }, { load() })
    }

    private fun start(): Boolean {
        if (!consent.canRequestAds()) return false
        if (!started) { started = true; MobileAds.initialize(context) }
        return true
    }

    private fun load() {
        if (ready != null || !start()) return
        InterstitialAd.load(context, BuildConfig.AD_INTERSTITIAL, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) { ready = ad }
        })
    }

    /** إن لم يكن الإعلان جاهزًا يتابع المستخدم فورًا دون انتظار. */
    fun interstitial(activity: Activity, then: () -> Unit) {
        val ad = ready ?: return then()
        ready = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() = then()
            override fun onAdFailedToShowFullScreenContent(e: AdError) = then()
        }
        ad.show(activity)
    }

    /** الخادم هو من يضيف الرصيد بعد تأكيد Google الموقّع؛ لا نثق بالجهاز وحده. */
    fun rewarded(activity: Activity, uid: String, done: (earned: Boolean) -> Unit) {
        if (!start()) return done(false)
        RewardedAd.load(context, BuildConfig.AD_REWARDED, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdFailedToLoad(e: LoadAdError) = done(false)
            override fun onAdLoaded(ad: RewardedAd) {
                var earned = false
                ad.setServerSideVerificationOptions(ServerSideVerificationOptions.Builder().setUserId(uid).build())
                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() = done(earned)
                    override fun onAdFailedToShowFullScreenContent(e: AdError) = done(false)
                }
                ad.show(activity) { earned = true }
            }
        })
    }
}
