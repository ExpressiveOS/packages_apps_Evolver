/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.miscellaneous

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.settings.core.SubSettingLauncher
import android.provider.Settings
import android.util.Xml
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import com.android.settingslib.search.SearchIndexableRaw
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.json.JSONArray
import org.json.JSONObject

@SearchIndexable
class TrickyStore : SettingsPreferenceFragment() {

    private val ui = TsUiState()

    // ----- Revocation status enum -------------------------------------------

    private enum class RevocationStatus {
        UNKNOWN, CHECKING, VALID, REVOKED, SUSPENDED, EXPIRING_SOON,
        CHAIN_INVALID, UNTRUSTED_ROOT
    }

    // ---- State --------------------------------------------------------------

    private var currentRevocationStatus: RevocationStatus = RevocationStatus.UNKNOWN
    private var currentRevocationReason: String = ""   // e.g. "KEY_COMPROMISE"
    private var isCheckInProgress = false
    private var isKeyboxPickerOpen = false
    private var cachedKeyboxSummary: EosIntegrityClient.KeyboxSummary? = null

    // Set by a manual keybox import; consumed once the revocation check that follows it
    // finishes, so the Play Store wipe prompt never competes with a keep/replace dialog.
    private var offerWipeAfterCheck = false

    // ---- Trust anchors (SHA-256 of DER-encoded cert) ------------------------

    companion object {
        @JvmField
        val SEARCH_INDEX_DATA_PROVIDER = object : BaseSearchIndexProvider() {
            override fun getRawDataToIndex(
                context: Context,
                enabled: Boolean
            ): List<SearchIndexableRaw> {
                val res = context.resources
                val raw = SearchIndexableRaw(context).apply {
                    key = "tricky_store"
                    title = res.getString(R.string.tricky_store_title)
                    screenTitle = res.getString(R.string.spoofing_title)
                }
                return listOf(raw)
            }
        }

        private const val TAG = "TrickyStore"

        private val PACKAGE_REGEX = Regex("""[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)*""")
        private val TARGET_LINE_REGEX = Regex("""[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)*\s*[?!-]?""")

        // Mode strings TrickyStoreService.parseTargetsJson accepts; anything else there
        // falls back to AUTO, so the UI refuses it rather than let it degrade silently.
        private val VALID_TARGET_MODES = setOf("AUTO", "LEAF_HACK", "GENERATE", "SKIP")

        private const val MAX_IMPORT_BYTES = 1024 * 1024 // 1 MiB

        // Keys & setting names
        internal const val KEYBOX_KEY                 = "spoof_trickystore_keybox"
        private const val KEYBOX_SOURCE_KEY          = "spoof_trickystore_keybox_source"
        private const val KEYBOX_SOURCE_OFFICIAL     = "official"
        private const val KEYBOX_SOURCE_USER         = "user"
        private const val TARGET_KEY                 = TrickyStoreAppSettings.TARGET_KEY
        internal const val PATCH_KEY                 = "spoof_trickystore_patch"
        private const val LAST_FETCHED_KEY           = "spoof_trickystore_last_fetched"
        internal const val LAST_REVOCATION_CHECK_KEY  = "spoof_trickystore_last_revocation_check"
        private const val LAST_NO_VALID_KEY          = "spoof_trickystore_last_no_valid"
        internal const val LAST_REVOCATION_STATUS_KEY = "spoof_trickystore_last_revocation_status"
        private const val LAST_REVOCATION_REASON_KEY = "spoof_trickystore_last_revocation_reason"

        private const val TRICKYSTORE_ENABLED_KEY    = "spoof_trickystore_enabled"

        private const val VENDING_PACKAGE            = "com.android.vending"
        private const val DROIDGUARD_PACKAGE         = "com.google.android.gms.unstable"
        private const val GMS_PACKAGE                = "com.google.android.gms"
        private const val GMS_PERSISTENT_PACKAGE     = "com.google.android.gms.persistent"
        private const val RKPD_PACKAGE               = "com.google.android.rkpdapp"
        private const val GSF_PACKAGE                = "com.google.android.gsf"
        private const val CONTACT_KEYS_PACKAGE       = "com.google.android.contactkeys"
        private const val SAFETY_CORE_PACKAGE        = "com.google.android.safetycore"
        private const val VELVET_PACKAGE             = "com.google.android.googlequicksearchbox"

        private const val KEYBOX_REPO_URL =
            "https://keybox.kowx712.cc/"

        private fun readBytesBounded(input: InputStream, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("File exceeds ${maxBytes / 1024} KiB limit")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        /**
         * Puts the spoofing settings back to a fresh-install state: the PIF
         * config, patch level and GameProps config are cleared and the
         * TrickyStore target list is reseeded with the defaults. The keybox is
         * kept, since it may be the user's own and the official one is kept
         * current by AxSpoofManager anyway. Mirrors AlwaysStrong's
         * reset_defaults.sh, which also keeps the keybox.
         *
         * Nothing is fetched here. AxSpoofManager watches the PIF config and,
         * a few seconds after it goes empty, refreshes the fingerprint and patch
         * level itself (from the built-in profiles when offline). Order matters
         * for that: the fetch cooldown is zeroed first and the PIF config is
         * cleared last, so the refresh sees a fully reset state.
         */
        @JvmStatic
        fun resetAllSpoofDefaults(context: Context) {
            if (EosIntegrityClient.isAvailable()) {
                EosIntegrityClient.resetDefaults()
            }
            val resolver = context.contentResolver
            Settings.Secure.putLong(resolver, PlayIntegrityFix.LAST_AUTO_FETCH_KEY, 0L)
            Settings.Secure.putString(
                resolver, TARGET_KEY, TrickyStoreAppSettings.buildDefaultTargetSeed())
            Settings.Secure.putString(resolver, PATCH_KEY, "")
            Settings.Secure.putString(resolver, Settings.Secure.SPOOF_GAMEPROPS_CONFIG, "")
            Settings.Secure.putString(resolver, PlayIntegrityFix.PIF_CONFIG_KEY, "")
        }
    }

    // ---- Properties ---------------------------------------------------------

    private val isTrickyStoreEnabled: Boolean
        get() = Settings.System.getInt(
            requireContext().contentResolver, TRICKYSTORE_ENABLED_KEY, 1) != 0

    // ---- Activity-result launchers ------------------------------------------

    private val keyboxPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isKeyboxPickerOpen = false
        if (!isAdded || view == null) return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        val appContext = context?.applicationContext ?: return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val rawXml = withContext(Dispatchers.IO) {
                    val bytes = appContext.contentResolver.openInputStream(uri)
                        ?.use { readBytesBounded(it, MAX_IMPORT_BYTES) } ?: ByteArray(0)
                    bytes.toString(Charsets.UTF_8)
                }
                if (!isAdded) return@launch
                // The framework rejects a keybox that fails these checks, so refuse it here
                // instead of storing something that silently never takes effect.
                val problem = withContext(Dispatchers.IO) { keyboxProblem(rawXml) }
                if (!isAdded) return@launch
                if (problem != null) {
                    toast(getString(R.string.ts_fetch_keybox_failed, problem))
                    return@launch
                }
                if (!EosIntegrityClient.isAvailable()) {
                    Log.e(TAG, "EosIntegrityService unavailable; refusing to store keybox in Settings.Secure")
                    toast(getString(R.string.ts_fetch_keybox_failed, "Integrity service unavailable"))
                    return@launch
                }
                val rpc = withContext(Dispatchers.IO) {
                    EosIntegrityClient.importUserKeybox(rawXml)
                }
                if (!isAdded) return@launch
                if (rpc != null && rpc.ok) {
                    toast(getString(R.string.ts_keybox_imported))
                    currentRevocationStatus = RevocationStatus.UNKNOWN
                    currentRevocationReason = ""
                    refreshStatus()
                    offerWipeAfterCheck = true
                    checkKeyboxRevocation()
                } else {
                    toast(getString(R.string.ts_fetch_keybox_failed, rpc?.message ?: "IPC error"))
                }
            } catch (e: Exception) {
                if (isAdded) toast(getString(R.string.ts_failed, e.message ?: ""))
            }
        }
    }

    private val targetPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (!isAdded || view == null) return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        val appContext = context?.applicationContext ?: return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)
                        ?.use { readBytesBounded(it, MAX_IMPORT_BYTES).toString(StandardCharsets.UTF_8) } ?: ""
                }
                if (!isAdded) return@launch
                importTargets(text)
            } catch (e: Exception) {
                if (isAdded) toast(getString(R.string.ts_failed, e.message ?: ""))
            }
        }
    }

    /**
     * Accepts the framework's two target formats: one package per line with an optional
     * mode suffix (`?` leaf, `!` cert, `-` skip, `#` comments), or a JSON array of
     * {"package", "mode"} objects. Anything else is refused instead of being stored.
     */
    private suspend fun importTargets(raw: String) {
        val text = raw.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) {
            toast(getString(R.string.ts_target_list_invalid, "-"))
            return
        }
        if (text.startsWith("[")) {
            try {
                val array = JSONArray(text)
                for (i in 0 until array.length()) {
                    val obj = array.get(i) as JSONObject
                    val pkg = obj.getString("package")
                    require(PACKAGE_REGEX.matches(pkg)) { pkg }
                    obj.optString("mode").takeIf { it.isNotEmpty() }?.let { mode ->
                        require(mode.uppercase() in VALID_TARGET_MODES) { "mode: $mode" }
                    }
                }
            } catch (e: Exception) {
                toast(getString(R.string.ts_target_list_invalid, e.message ?: "JSON"))
                return
            }
        } else {
            val bad = text.lines().map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !TARGET_LINE_REGEX.matches(it) }
            if (bad != null) {
                toast(getString(R.string.ts_target_list_invalid, bad))
                return
            }
        }
        val appContext = context?.applicationContext ?: return
        val rpcError = withContext(Dispatchers.IO) {
            if (EosIntegrityClient.isAvailable()) {
                val rpc = EosIntegrityClient.importUserTargets(text)
                if (rpc != null && !rpc.ok) {
                    return@withContext rpc.message.ifEmpty { rpc.code }
                }
            }
            Settings.Secure.putString(appContext.contentResolver, TARGET_KEY, text)
            null
        }
        if (!isAdded) return
        if (rpcError != null) {
            toast(getString(R.string.ts_target_list_invalid, rpcError))
            return
        }
        toast(getString(R.string.ts_target_list_imported))
        refreshStatus()
    }

    // ---- Lifecycle ----------------------------------------------------------

    private val actions = object : TsActions {
        override fun onEnabledChange(enabled: Boolean) {
            Settings.System.putInt(
                requireContext().contentResolver, TRICKYSTORE_ENABLED_KEY, if (enabled) 1 else 0)
            ui.enabled = enabled
            if (enabled) refreshStatus()
        }

        override fun onFetchKeybox() = openKeyboxRepository()

        override fun onImportKeybox() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:Download",
                    ),
                )
            }
            isKeyboxPickerOpen = true
            keyboxPicker.launch(intent)
        }

        override fun onDeleteKeybox() = showDeleteKeyboxDialog()

        override fun onCheckRevocation() = checkKeyboxRevocation()

        override fun onManageTargets() {
            SubSettingLauncher(requireContext())
                .setDestination(TrickyStoreAppSettings::class.java.name)
                .setTitleRes(R.string.ts_manage_target_apps)
                .setSourceMetricsCategory(getMetricsCategory())
                .launch()
        }

        override fun onImportTargets() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/*"
            }
            targetPicker.launch(intent)
        }

        override fun onEditPatch() = showPatchDateDialog()

        override fun onConfirmDeleteKeybox() = deleteKeybox()

        // Explicit request: ignore the cooldown, keep the old keybox on failure
        override fun onReplaceKeybox() = openKeyboxRepository()

        override fun onSavePatch(value: String): String? {
            if (value.isNotEmpty() && !isValidPatchContent(value)) {
                return getString(R.string.ts_invalid_patch_date)
            }
            Settings.Secure.putString(requireContext().contentResolver, PATCH_KEY, value)
            refreshStatus()
            return null
        }

        override fun onWipePlayStore(wipe: Boolean) {
            if (!wipe) return
            try {
                requireContext().packageManager.clearApplicationUserData(VENDING_PACKAGE, null)
            } catch (_: Exception) {}
        }

        override fun onDeletePatch() {
            Settings.Secure.putString(requireContext().contentResolver, PATCH_KEY, "")
            refreshStatus()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {}

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ExpressiveTheme {
                TrickyStoreContent(state = ui, actions = actions)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requireActivity().title = getString(R.string.tricky_store_title)

        // Restore persisted status (preferring privileged eos_integrity metadata when present)
        val summary = EosIntegrityClient.getKeyboxSummary()
        cachedKeyboxSummary = summary
        currentRevocationStatus = parseRevocationStatus(
            summary?.revocationStatus
                ?: Settings.Secure.getString(
                    requireContext().contentResolver, LAST_REVOCATION_STATUS_KEY)
        )
        currentRevocationReason = summary?.revocationReason
            ?: Settings.Secure.getString(
                requireContext().contentResolver, LAST_REVOCATION_REASON_KEY) ?: ""

        refreshStatus()
    }

    private fun parseRevocationStatus(raw: String?): RevocationStatus = when (raw) {
        "VALID"          -> RevocationStatus.VALID
        "REVOKED"        -> RevocationStatus.REVOKED
        "SUSPENDED"      -> RevocationStatus.SUSPENDED
        "EXPIRING_SOON"  -> RevocationStatus.EXPIRING_SOON
        "CHAIN_INVALID"  -> RevocationStatus.CHAIN_INVALID
        "UNTRUSTED_ROOT" -> RevocationStatus.UNTRUSTED_ROOT
        else             -> RevocationStatus.UNKNOWN
    }

    private fun hasInstalledKeybox(): Boolean {
        val summary = cachedKeyboxSummary ?: EosIntegrityClient.getKeyboxSummary()
        if (summary != null) {
            cachedKeyboxSummary = summary
            return summary.present
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (!isTrickyStoreEnabled) return

        val summary = cachedKeyboxSummary
        val lastChecked = summary?.lastCheckedMs
            ?: Settings.Secure.getLong(
                requireContext().contentResolver, LAST_REVOCATION_CHECK_KEY, 0L)
        val overADay = System.currentTimeMillis() - lastChecked > TimeUnit.HOURS.toMillis(24)
        // A keybox with no stored result (one the framework swapped in) is checked now: the
        // Spoofing payments row says "Check" and sends the user here.
        val storedStatus = summary?.revocationStatus
            ?: Settings.Secure.getString(
                requireContext().contentResolver, LAST_REVOCATION_STATUS_KEY)
        val unchecked = hasInstalledKeybox() && storedStatus.isNullOrEmpty()
        if ((overADay || unchecked) && !isCheckInProgress) {
            checkKeyboxRevocation()
        }
    }

    // ---- UI refresh ---------------------------------------------------------

    private fun refreshStatus() {
        val resolver = requireContext().contentResolver
        val summary = EosIntegrityClient.getKeyboxSummary()
        cachedKeyboxSummary = summary
        if (summary != null && !isCheckInProgress) {
            currentRevocationStatus = parseRevocationStatus(summary.revocationStatus)
            currentRevocationReason = summary.revocationReason
        }
        val keyboxExists = summary?.present == true

        // Count only installed targets: uninstalled defaults stay in the stored list so they
        // apply once installed, but they aren't "configured" from the user's view.
        val targets = TrickyStoreAppSettings.installedTargets(
            requireContext().packageManager,
            TrickyStoreAppSettings.parseTargetList(Settings.Secure.getString(resolver, TARGET_KEY)),
        )
        ui.enabled = isTrickyStoreEnabled
        ui.keyboxExists = keyboxExists
        ui.targetCount = targets.size

        val patchDate = Settings.Secure.getString(resolver, PATCH_KEY)
        ui.patchStale = !patchDate.isNullOrEmpty() && isPatchDateStale(patchDate)
        ui.patchSummary =
            if (!patchDate.isNullOrEmpty()) {
                if (ui.patchStale) getString(R.string.ts_patch_stale_warning, patchDate)
                else patchDate
            } else {
                getString(R.string.ts_no_patch)
            }

        ui.verificationSummary = buildVerificationSummary(targets)

        applyRevocationUi(currentRevocationStatus, currentRevocationReason)
        updateFetchButtonState(keyboxExists)
    }

    private fun applyRevocationUi(status: RevocationStatus, reason: String = "") {
        if (!isAdded) return

        val reasonSuffix = if (reason.isNotEmpty()) " ($reason)" else ""

        // Chip label, chip tone and the descriptive summary for each status.
        val (chip, tone, summary) = when (status) {
            RevocationStatus.VALID -> Triple(
                getString(R.string.ts_chip_valid), ExpressiveTone.Positive,
                getString(R.string.ts_revocation_valid))
            RevocationStatus.REVOKED -> Triple(
                getString(R.string.ts_revocation_revoked, ""), ExpressiveTone.Negative,
                getString(R.string.ts_revocation_revoked, reasonSuffix))
            RevocationStatus.SUSPENDED -> Triple(
                getString(R.string.ts_revocation_suspended, ""), ExpressiveTone.Warning,
                getString(R.string.ts_revocation_suspended, reasonSuffix))
            RevocationStatus.EXPIRING_SOON -> Triple(
                getString(R.string.ts_chip_expiring), ExpressiveTone.Warning,
                getString(R.string.ts_revocation_expiring_soon))
            RevocationStatus.CHAIN_INVALID -> Triple(
                getString(R.string.ts_chip_invalid), ExpressiveTone.Negative,
                getString(R.string.ts_revocation_chain_invalid))
            RevocationStatus.UNTRUSTED_ROOT -> Triple(
                getString(R.string.ts_chip_unknown_root), ExpressiveTone.Warning,
                getString(R.string.ts_revocation_untrusted_root))
            RevocationStatus.CHECKING -> Triple(
                getString(R.string.ts_chip_checking), ExpressiveTone.Neutral,
                getString(R.string.ts_revocation_checking))
            RevocationStatus.UNKNOWN -> Triple(
                getString(R.string.ts_chip_unchecked), ExpressiveTone.Neutral,
                if (hasInstalledKeybox())
                    getString(R.string.ts_revocation_not_yet_checked)
                else
                    getString(R.string.ts_revocation_no_keybox))
        }

        ui.revocationChip = chip
        ui.revocationTone = tone
        ui.revocationChecking = status == RevocationStatus.CHECKING
        val lastChecked = getLastRevocationCheckedFormatted()
        ui.revocationSummary = if (status == RevocationStatus.CHECKING || lastChecked == null)
            summary
        else
            "$summary\n${getString(R.string.ts_revocation_last_checked, lastChecked)}"
    }

    private fun updateFetchButtonState(keyboxExists: Boolean) {
        ui.fetching = false
        ui.fetchEnabled = true
        ui.fetchSummary = if (keyboxExists && currentRevocationStatus == RevocationStatus.VALID) {
            getString(R.string.ts_fetch_keybox_blocked)
        } else {
            getString(R.string.ts_fetch_keybox_summary)
        }
    }

    // ---- Revocation check ---------------------------------------------------

    private fun checkKeyboxRevocation() {
        if (isCheckInProgress) return
        if (!EosIntegrityClient.isAvailable()) {
            Log.e(TAG, "EosIntegrityService unavailable; cannot check keybox revocation")
            ui.revocationChecking = false
            ui.revocationSummary = getString(R.string.ts_revocation_error, "Integrity service unavailable")
            offerWipeIfPending(null)
            return
        }
        if (!hasInstalledKeybox()) {
            currentRevocationStatus = RevocationStatus.UNKNOWN
            currentRevocationReason = ""
            applyRevocationUi(RevocationStatus.UNKNOWN)
            updateFetchButtonState(keyboxExists = false)
            return
        }
        if (!isAdded || view == null) return
        isCheckInProgress = true
        currentRevocationStatus = RevocationStatus.CHECKING
        applyRevocationUi(RevocationStatus.CHECKING)
        updateFetchButtonState(keyboxExists = true)

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    EosIntegrityClient.checkKeyboxRevocation()
                }
                if (!isAdded) return@launch
                if (summary != null) {
                    cachedKeyboxSummary = summary
                    val status = parseRevocationStatus(summary.revocationStatus)
                    val reason = summary.revocationReason
                    currentRevocationStatus = status
                    currentRevocationReason = reason
                    applyRevocationUi(status, reason)
                    updateFetchButtonState(keyboxExists = summary.present)
                    refreshStatus()
                    handleActionableStatus(status)
                    offerWipeIfPending(status)
                } else {
                    ui.revocationChecking = false
                    ui.revocationSummary = getString(R.string.ts_revocation_error, "IPC error")
                    offerWipeIfPending(null)
                }
            } finally {
                isCheckInProgress = false
            }
        }
    }

    private fun handleActionableStatus(status: RevocationStatus) {
        when (status) {
            RevocationStatus.REVOKED, RevocationStatus.SUSPENDED -> {
                // Never wipe here: prompt the user to download a replacement and import it.
                toast(getString(
                    if (status == RevocationStatus.REVOKED)
                        R.string.ts_fetch_keybox_revoked_refetch
                    else
                        R.string.ts_fetch_keybox_suspended_refetch
                ))
            }
            RevocationStatus.EXPIRING_SOON -> {
                showExpiringSoonDialog()
            }
            RevocationStatus.CHAIN_INVALID -> {
                if (isUserImportedKeybox()) showChainInvalidDialog()
                // else: official keybox with chain issues — leave it alone,
                // strong integrity may still pass
            }
            RevocationStatus.UNTRUSTED_ROOT -> {
                if (isUserImportedKeybox()) showUntrustedRootDialog()
                // else: same, leave official keybox in place
            }
            else -> Unit
        }
    }

    // ---- Interactive keybox repository handoff ------------------------------

    private fun openKeyboxRepository() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(KEYBOX_REPO_URL)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.ts_fetch_keybox_no_browser))
        }
    }

    // ---- Cooldown helpers ---------------------------------------------------

    private fun isNoValidCooldownActive(): Boolean {
        val last = Settings.Secure.getLong(
            requireContext().contentResolver, LAST_NO_VALID_KEY, 0L)
        return last > 0L &&
               System.currentTimeMillis() - last < TimeUnit.HOURS.toMillis(24)
    }

    private fun markNoValidKeyboxFound() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_NO_VALID_KEY,
            System.currentTimeMillis())
    }

    private fun clearNoValidKeyboxCooldown() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_NO_VALID_KEY, 0L)
    }

    // ---- Timestamp helpers --------------------------------------------------

    private fun saveLastFetchedTimestamp() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_FETCHED_KEY,
            System.currentTimeMillis())
    }

    private fun getLastFetchedFormatted(): String? {
        val millis = cachedKeyboxSummary?.lastFetchedMs
            ?: Settings.Secure.getLong(
                requireContext().contentResolver, LAST_FETCHED_KEY, 0L)
        if (millis == 0L) return null
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }

    private fun getLastRevocationCheckedFormatted(): String? {
        val millis = cachedKeyboxSummary?.lastCheckedMs
            ?: Settings.Secure.getLong(
                requireContext().contentResolver, LAST_REVOCATION_CHECK_KEY, 0L)
        if (millis == 0L) return null
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }

    // ---- Verification-mode summary ------------------------------------------

    private fun buildVerificationSummary(targets: Map<String, TargetMode>): String {
        if (targets.isEmpty()) return getString(R.string.ts_verification_mode_auto)
        val counts = targets.values.groupingBy { it }.eachCount()
        return buildList {
            counts[TargetMode.AUTO]?.let { add(getString(R.string.ts_verification_auto_count, it)) }
            counts[TargetMode.CERT_GEN]?.let { add(getString(R.string.ts_verification_cert_count, it)) }
            counts[TargetMode.LEAF_HACK]?.let { add(getString(R.string.ts_verification_leaf_count, it)) }
            counts[TargetMode.SKIP]?.let { add(getString(R.string.ts_verification_skip_count, it)) }
        }.joinToString(" · ")
    }

    // ---- Dialogs ------------------------------------------------------------

    private fun showDeleteKeyboxDialog() {
        ui.dialog = TsDialog.DeleteKeybox
    }

    private fun deleteKeybox() {
        try {
            if (!EosIntegrityClient.isAvailable()) {
                Log.e(TAG, "EosIntegrityService unavailable; cannot delete keybox")
                toast(getString(R.string.ts_failed, "Integrity service unavailable"))
                return
            }
            EosIntegrityClient.deleteKeybox()
            cachedKeyboxSummary = null
            // Scrub any pre-migration legacy entry; never writes key material.
            Settings.Secure.putString(
                requireContext().contentResolver, KEYBOX_KEY, "")
            Settings.Secure.putLong(
                requireContext().contentResolver, LAST_FETCHED_KEY, 0L)
            toast(getString(R.string.ts_keybox_deleted))
            currentRevocationStatus = RevocationStatus.UNKNOWN
            currentRevocationReason = ""
            Settings.Secure.putString(
                requireContext().contentResolver, LAST_REVOCATION_STATUS_KEY, "")
            Settings.Secure.putString(
                requireContext().contentResolver, LAST_REVOCATION_REASON_KEY, "")
            Settings.Secure.putString(
                requireContext().contentResolver, KEYBOX_SOURCE_KEY, "")
            clearNoValidKeyboxCooldown()
            Settings.Secure.putLong(
                requireContext().contentResolver, LAST_REVOCATION_CHECK_KEY, 0L)
            refreshStatus()
        } catch (e: Exception) {
            toast(getString(R.string.ts_failed, e.message ?: ""))
        }
    }

    /**
     * Offers to clear Play Store data once per manual keybox import, after its revocation check.
     * Skipped when the check raised its own dialog, or flagged the keybox revoked/suspended (it is
     * about to be replaced), and never for the silent auto-fetch, which only force-stops.
     */
    private fun offerWipeIfPending(status: RevocationStatus?) {
        if (!offerWipeAfterCheck) return
        offerWipeAfterCheck = false
        if (!isAdded || ui.dialog != null) return
        if (status == RevocationStatus.REVOKED || status == RevocationStatus.SUSPENDED) return
        ui.dialog = TsDialog.WipePlayStore
    }

    // The three prompts below are raised from the async revocation check. They never replace a
    // dialog that is already open, so a half-typed patch date is not lost; the status is
    // persisted and prompts again on the next check.

    private fun showUntrustedRootDialog() {
        if (!isAdded || ui.dialog != null) return
        ui.dialog = TsDialog.UntrustedRoot
    }

    private fun showChainInvalidDialog() {
        if (!isAdded || ui.dialog != null) return
        ui.dialog = TsDialog.ChainInvalid
    }

    private fun showExpiringSoonDialog() {
        if (!isAdded || ui.dialog != null) return
        val expiryStr = currentRevocationReason.ifEmpty { getString(R.string.ts_expiry_unknown) }
        ui.dialog = TsDialog.ExpiringSoon(expiryStr)
    }

    /**
     * Returns true if [value] is valid security_patch.txt content.
     * Accepts:
     *   - A single YYYY-MM-DD date
     *   - A YYYY-MM-<DD> template (e.g. "YYYY-MM-05")
     *   - Multi-line per-package block format:
     *       [com.package.name]
     *       system=no
     *       all=2026-07-05
     */
    private fun isValidPatchContent(value: String): Boolean {
        val dateRe    = Regex("""\d{4}-\d{2}-\d{2}""")
        val templateRe = Regex("""YYYY-MM-\d{2}""")
        if (dateRe.matches(value.trim())) return true
        if (templateRe.matches(value.trim())) return true
        return value.lines()
            .filter { it.isNotBlank() && !it.trim().startsWith("#") }
            .all { line ->
                val t = line.trim()
                when {
                    t.startsWith("[") && t.endsWith("]") -> true  // section header
                    t.contains("=") -> {
                        val v = t.substringAfter("=").trim()
                        dateRe.matches(v) ||
                        templateRe.matches(v) ||
                        v.equals("no", ignoreCase = true) ||
                        v.equals("prop", ignoreCase = true)
                    }
                    else -> false
                }
            }
    }

    private fun showPatchDateDialog() {
        val current = Settings.Secure.getString(
            requireContext().contentResolver, PATCH_KEY) ?: ""
        ui.dialog = TsDialog.PatchDate(current)
    }

    private fun isUserImportedKeybox(): Boolean {
        val summary = cachedKeyboxSummary
        if (summary != null) return summary.source == KEYBOX_SOURCE_USER
        return Settings.Secure.getString(
            requireContext().contentResolver, KEYBOX_SOURCE_KEY) == KEYBOX_SOURCE_USER
    }

    // ---- GMS kill -----------------------------------------------------------

    private fun killGms() {
        try {
            val am =
                requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            listOf(
                VENDING_PACKAGE, DROIDGUARD_PACKAGE, GMS_PACKAGE,
                GMS_PERSISTENT_PACKAGE, RKPD_PACKAGE, GSF_PACKAGE,
                CONTACT_KEYS_PACKAGE, SAFETY_CORE_PACKAGE, VELVET_PACKAGE
            ).forEach { am.forceStopPackage(it) }
            // Force-stop only, like AxSpoofManager.killGmsFamily(). Clearing Play Store data
            // on every keybox import/fetch (including the silent auto-replace) signed users out.
        } catch (_: Exception) {}
    }

    /**
     * Same acceptance rules as the framework: TrickyStoreService.isValidKeyboxXml() plus
     * KeyBoxManager's check that NumberOfKeyboxes matches either the number of <Keybox>
     * elements or the number of <Key> elements holding a complete key (algorithm + private
     * key + certificate). Returns null when the keybox is acceptable, otherwise a short
     * reason.
     */
    private fun keyboxProblem(rawXml: String): String? {
        // isValidKeyboxXml() looks at the raw text, KeyBoxManager parses the sanitized one.
        if (!rawXml.contains("<Key algorithm=\"ecdsa\">") && !rawXml.contains("<Key algorithm=\"rsa\">")) {
            return "No ECDSA or RSA key block"
        }
        if (!rawXml.contains("<serial>") && !rawXml.contains("DeviceID")) {
            return "No serial or DeviceID"
        }
        val xml = sanitizeKeyboxXml(rawXml)
        var declared: Int? = null
        var parsedBoxes = 0
        var parsedKeys = 0
        var sawKeyboxTag = false
        var boxHasKey = false
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml))
            var inKey = false
            var algorithm: String? = null
            var hasPrivateKey = false
            var certs = 0
            var text: StringBuilder? = null
            var event = p.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (p.name) {
                            "Keybox" -> {
                                sawKeyboxTag = true
                                boxHasKey = false
                            }
                            "Key" -> {
                                inKey = true
                                algorithm = p.getAttributeValue(null, "algorithm")
                                hasPrivateKey = false
                                certs = 0
                            }
                            "PrivateKey", "Certificate" -> if (inKey) text = StringBuilder()
                            "NumberOfKeyboxes" -> if (!inKey) text = StringBuilder()
                        }
                    }
                    XmlPullParser.TEXT -> text?.append(p.text)
                    XmlPullParser.END_TAG -> {
                        when (p.name) {
                            "PrivateKey" -> {
                                if (text?.isNotBlank() == true) hasPrivateKey = true
                                text = null
                            }
                            "Certificate" -> {
                                if (text?.isNotBlank() == true) certs++
                                text = null
                            }
                            "NumberOfKeyboxes" -> {
                                declared = text?.toString()?.trim()?.toIntOrNull()
                                text = null
                            }
                            "Key" -> {
                                inKey = false
                                if (algorithm != null && hasPrivateKey && certs > 0) {
                                    parsedKeys++
                                    boxHasKey = true
                                }
                            }
                            "Keybox" -> {
                                if (boxHasKey) parsedBoxes++
                                boxHasKey = false
                            }
                        }
                    }
                }
                event = p.next()
            }
        } catch (_: Exception) {
            return "Not a valid keybox XML"
        }
        // A document without <Keybox> wrappers holds a single implicit box.
        if (!sawKeyboxTag && parsedKeys > 0) parsedBoxes = 1
        val count = declared
        // Generators disagree on whether NumberOfKeyboxes counts <Keybox> or <Key> elements,
        // and KeyBoxManager accepts either. Only a document matching neither is incomplete.
        if (count != null && count != parsedBoxes && count != parsedKeys) {
            return "Declares $count keybox(es) but $parsedBoxes box(es) / $parsedKeys key(s) parsed"
        }
        return null
    }

    /** KeyBoxManager.sanitizeXml(): trim, strip a leading BOM, strip XML comments. */
    private fun sanitizeKeyboxXml(content: String): String {
        var s = content.trim()
        for (bom in listOf("\uFEFF", "\uFFFE", "\u0000\uFEFF")) {
            if (s.startsWith(bom)) s = s.substring(bom.length)
        }
        return s.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "").trim()
    }

    /**
     * Returns true if [patchDate] (a single YYYY-MM-DD value, not the
     * multi-line per-package block format) is more than 12 months old.
     * Unparsable input returns false — we don't warn on values we can't read.
     */
    private fun isPatchDateStale(patchDate: String): Boolean {
        val dateRe = Regex("""\d{4}-\d{2}-\d{2}""")
        val trimmed = patchDate.trim()
        if (!dateRe.matches(trimmed)) return false
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
            val patchMs = sdf.parse(trimmed)?.time ?: return false
            System.currentTimeMillis() - patchMs > TimeUnit.DAYS.toMillis(365)
        } catch (_: Exception) {
            false
        }
    }

    // ---- Misc ---------------------------------------------------------------

    private fun toast(msg: String) {
        val ctx = context ?: return
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO
}
