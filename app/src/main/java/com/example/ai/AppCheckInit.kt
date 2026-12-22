package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val DEBUG_TOKEN_FROM_INTENT_KEY = "jarvis_debug_token_from_intent"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

@Volatile
var appCheckProviderLabel: String = "unconfigured"
    private set

private fun installRecaptchaProvider(context: Context): Boolean {
    val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
    if (resId == 0) {
        Log.e(TAG, "recaptcha_site_key string resource not found in package.")
        appCheckProviderLabel = "reCAPTCHA (missing key)"
        return false
    }
    val siteKey = context.getString(resId)
    if (siteKey.isBlank()) {
        Log.e(TAG, "recaptcha_site_key resource string is blank.")
        appCheckProviderLabel = "reCAPTCHA (blank key)"
        return false
    }
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
    )
    appCheckProviderLabel = if (BuildConfig.DEBUG) "reCAPTCHA (debug build)" else "reCAPTCHA (release build)"
    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed ($appCheckProviderLabel).")
    return true
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        if (BuildConfig.DEBUG) {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            val hasTrustedToken = prefs.getBoolean(DEBUG_TOKEN_FROM_INTENT_KEY, false) &&
                !prefs.getString(DEBUG_SECRET_KEY, null).isNullOrEmpty()

            if (!debugToken.isNullOrEmpty()) {
                // Synchronous commit() ensures the secret is written before DebugAppCheckProviderFactory initializes.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .putBoolean(DEBUG_TOKEN_FROM_INTENT_KEY, true)
                    .commit()
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                appCheckProviderLabel = "Debug (intent token)"
                Log.d(TAG, "App Check debug secret configured and DebugAppCheckProviderFactory installed.")
            } else if (hasTrustedToken) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                appCheckProviderLabel = "Debug (saved intent token)"
                Log.d(TAG, "Using trusted persisted debug secret with DebugAppCheckProviderFactory.")
            } else {
                // Sideloaded debug APK on a real phone has no emulator debug token extra;
                // clear any stale unregistered auto-generated token and use reCAPTCHA Enterprise.
                if (prefs.contains(DEBUG_SECRET_KEY)) {
                    prefs.edit().remove(DEBUG_SECRET_KEY).commit()
                }
                Log.w(TAG, "No trusted debug token found; using RecaptchaAppCheckProviderFactory.")
                if (!installRecaptchaProvider(context)) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    appCheckProviderLabel = "Debug (no token)"
                    Log.w(TAG, "DebugAppCheckProviderFactory installed without a registered token.")
                }
            }
        } else {
            installRecaptchaProvider(context)
        }
    } catch (e: Exception) {
        appCheckProviderLabel = "init error: ${e.javaClass.simpleName}"
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

fun saveCustomDebugToken(context: Context, rawToken: String): Boolean {
    if (!BuildConfig.DEBUG) return false
    val token = rawToken.trim()
    if (token.isEmpty()) return false
    return try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        prefs.edit()
            .putString(DEBUG_SECRET_KEY, token)
            .putBoolean(DEBUG_TOKEN_FROM_INTENT_KEY, true)
            .commit()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to save custom debug token", e)
        false
    }
}

fun clearCustomDebugToken(context: Context): Boolean {
    if (!BuildConfig.DEBUG) return false
    return try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        prefs.edit()
            .remove(DEBUG_SECRET_KEY)
            .putBoolean(DEBUG_TOKEN_FROM_INTENT_KEY, false)
            .commit()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to clear custom debug token", e)
        false
    }
}
