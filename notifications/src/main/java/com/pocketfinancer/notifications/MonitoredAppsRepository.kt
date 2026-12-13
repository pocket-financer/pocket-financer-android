package com.pocketfinancer.notifications

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.pocketfinancer.data.db.dao.MonitoredAppDao
import com.pocketfinancer.data.db.entity.MonitoredAppEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class CatalogAppEntry(
    val packageName: String,
    val displayName: String,
    val category: String
)

/**
 * Manages the allowlist of installed apps whose notifications are monitored.
 *
 * Uses Play-Store-safe `<queries>` (`ACTION_MAIN` + `CATEGORY_LAUNCHER`) and
 * never requests `QUERY_ALL_PACKAGES`. Automatically enables installed apps
 * matched against `app-catalog.json` on first discovery while preserving any
 * explicit user toggles.
 */
@Singleton
class MonitoredAppsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val monitoredAppDao: MonitoredAppDao
) {
    fun observeMonitoredApps(): Flow<List<MonitoredAppEntity>> =
        monitoredAppDao.observeAll()

    suspend fun getAllMonitoredApps(): List<MonitoredAppEntity> =
        monitoredAppDao.getAllOnce()

    suspend fun getEnabledPackages(): Set<String> =
        monitoredAppDao.getEnabledOnce().map { it.packageName }.toSet()

    suspend fun isAppMonitored(packageName: String): Boolean {
        if (packageName.isBlank() || packageName == context.packageName) return false
        return monitoredAppDao.isPackageEnabled(packageName)
    }

    suspend fun getEntry(packageName: String): MonitoredAppEntity? =
        monitoredAppDao.getByPackage(packageName)

    suspend fun setAppEnabled(packageName: String, enabled: Boolean) {
        if (packageName == context.packageName) return
        val existing = monitoredAppDao.getByPackage(packageName)
        if (existing != null) {
            monitoredAppDao.setEnabled(
                packageName = packageName,
                enabled = enabled,
                userModified = true,
                updatedAt = System.currentTimeMillis()
            )
        } else {
            val catalog = loadCatalogByPackage()
            val catEntry = catalog[packageName]
            monitoredAppDao.upsert(
                MonitoredAppEntity(
                    packageName = packageName,
                    displayName = catEntry?.displayName ?: resolveAppLabel(packageName),
                    category = catEntry?.category ?: "other",
                    enabled = enabled,
                    autoMatchedFromCatalog = catEntry != null,
                    userModified = true,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun discoverAndSyncInstalledApps(): List<MonitoredAppEntity> = withContext(Dispatchers.IO) {
        val catalog = loadCatalogByPackage()
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        val existingByPkg = monitoredAppDao.getAllOnce().associateBy { it.packageName }
        val now = System.currentTimeMillis()
        val toUpsert = mutableListOf<MonitoredAppEntity>()

        val seenPackages = mutableSetOf<String>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName?.trim().orEmpty()
            if (pkg.isEmpty() || pkg == context.packageName || !seenPackages.add(pkg)) continue
            val catalogEntry = catalog[pkg]
            val existing = existingByPkg[pkg]
            if (existing == null) {
                val label = catalogEntry?.displayName
                    ?: runCatching { info.loadLabel(pm).toString().trim() }.getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                    ?: pkg
                toUpsert += MonitoredAppEntity(
                    packageName = pkg,
                    displayName = label,
                    category = catalogEntry?.category ?: "other",
                    enabled = catalogEntry != null,
                    autoMatchedFromCatalog = catalogEntry != null,
                    userModified = false,
                    updatedAt = now
                )
            } else if (!existing.userModified && catalogEntry != null && !existing.autoMatchedFromCatalog) {
                toUpsert += existing.copy(
                    displayName = catalogEntry.displayName,
                    category = catalogEntry.category,
                    enabled = true,
                    autoMatchedFromCatalog = true,
                    updatedAt = now
                )
            }
        }

        if (toUpsert.isNotEmpty()) {
            monitoredAppDao.upsertAll(toUpsert)
        }
        monitoredAppDao.getAllOnce()
    }

    internal fun loadCatalogByPackage(): Map<String, CatalogAppEntry> {
        val assetCatalog = runCatching {
            context.assets.open(PACKAGED_CATALOG_ASSET_PATH).bufferedReader().use { it.readText() }
        }.getOrNull()?.let(::parseCatalogJson)
        return if (!assetCatalog.isNullOrEmpty()) {
            assetCatalog
        } else {
            BUILT_IN_CATALOG.associateBy { it.packageName }
        }
    }

    private fun resolveAppLabel(packageName: String): String = runCatching {
        val pm = context.packageManager
        val appInfo = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(appInfo).toString().trim().ifEmpty { packageName }
    }.getOrDefault(packageName)

    companion object {
        const val PACKAGED_CATALOG_ASSET_PATH = "sms_processing/profiles/app-catalog.json"

        internal fun parseCatalogJson(jsonText: String): Map<String, CatalogAppEntry> = runCatching {
            val root = JSONObject(jsonText)
            val apps = root.optJSONArray("apps") ?: return@runCatching emptyMap()
            buildMap {
                for (i in 0 until apps.length()) {
                    val item = apps.optJSONObject(i) ?: continue
                    val displayName = item.optString("display_name").trim()
                    val category = item.optString("category", "other").trim().lowercase(Locale.ROOT)
                    val packages = item.optJSONArray("android_packages")
                    if (packages != null) {
                        for (j in 0 until packages.length()) {
                            val pkg = packages.optString(j).trim()
                            if (pkg.isNotEmpty() && displayName.isNotEmpty()) {
                                put(pkg, CatalogAppEntry(pkg, displayName, category))
                            }
                        }
                    }
                    val singlePkg = item.optString("package_name").trim()
                    if (singlePkg.isNotEmpty() && displayName.isNotEmpty()) {
                        put(singlePkg, CatalogAppEntry(singlePkg, displayName, category))
                    }
                }
            }
        }.getOrDefault(emptyMap())

        internal val BUILT_IN_CATALOG: List<CatalogAppEntry> = listOf(
            // India UPI & Wallets
            CatalogAppEntry("com.google.android.apps.nbu.paisa.user", "Google Pay", "upi"),
            CatalogAppEntry("com.phonepe.app", "PhonePe", "upi"),
            CatalogAppEntry("net.one97.paytm", "Paytm", "upi"),
            CatalogAppEntry("com.dreamplug.androidapp", "CRED", "upi"),
            CatalogAppEntry("in.org.npci.upiapp", "BHIM", "upi"),
            CatalogAppEntry("in.amazon.mShop.android.shopping", "Amazon Pay", "upi"),
            CatalogAppEntry("com.naviapp", "Navi", "upi"),
            CatalogAppEntry("com.csam.icici.bank.imobile", "iMobile Pay", "bank"),
            CatalogAppEntry("com.snapwork.hdfc", "HDFC Bank", "bank"),
            CatalogAppEntry("com.hdfcbank.payzapp", "PayZapp", "wallet"),
            CatalogAppEntry("com.axis.mobile", "Axis Mobile", "bank"),
            CatalogAppEntry("com.sbi.lotusintouch", "YONO SBI", "bank"),
            CatalogAppEntry("com.msf.kbank.mobile", "Kotak811", "bank"),
            // Global Wallets & P2P
            CatalogAppEntry("com.google.android.apps.walletnfcrel", "Google Wallet", "wallet"),
            CatalogAppEntry("com.samsung.android.spay", "Samsung Wallet", "wallet"),
            CatalogAppEntry("com.venmo", "Venmo", "p2p"),
            CatalogAppEntry("com.squareup.cash", "Cash App", "p2p"),
            CatalogAppEntry("com.paypal.android.p2pmobile", "PayPal", "p2p"),
            CatalogAppEntry("com.zellepay.zelle", "Zelle", "p2p"),
            // Global Neobanks & Fintechs
            CatalogAppEntry("co.uk.getmondo", "Monzo", "neobank"),
            CatalogAppEntry("com.revolut.revolut", "Revolut", "neobank"),
            CatalogAppEntry("com.transferwise.android", "Wise", "neobank"),
            CatalogAppEntry("com.starlingbank.android", "Starling Bank", "neobank"),
            CatalogAppEntry("de.number26.android", "N26", "neobank"),
            CatalogAppEntry("com.chime.banking", "Chime", "neobank"),
            CatalogAppEntry("com.sofi.mobile", "SoFi", "neobank"),
            // Global Banks
            CatalogAppEntry("com.chase.sig.android", "Chase", "bank"),
            CatalogAppEntry("com.infonow.bofa", "Bank of America", "bank"),
            CatalogAppEntry("com.wf.wellsfargomobile", "Wells Fargo", "bank"),
            CatalogAppEntry("com.konylabs.capitalone", "Capital One", "bank"),
            CatalogAppEntry("com.citi.citimobile", "Citi", "bank"),
            CatalogAppEntry("com.americanexpress.android.acctsvcs.us", "Amex", "bank"),
            CatalogAppEntry("uk.co.hsbc.hsbcukmobilebanking", "HSBC UK", "bank"),
            CatalogAppEntry("com.barclays.android.barclaysmobilebanking", "Barclays", "bank"),
            CatalogAppEntry("com.grppl.android.shell.CMBlloydsTSB73", "Lloyds Bank", "bank"),
            CatalogAppEntry("com.dbs.sg.dbsmbanking", "DBS digibank", "bank"),
            CatalogAppEntry("com.ocbc.mobile", "OCBC Digital", "bank"),
            CatalogAppEntry("com.uob.mighty.app", "UOB TMRW", "bank"),
            // Email / Alerts
            CatalogAppEntry("com.google.android.gm", "Gmail", "mail"),
            CatalogAppEntry("com.microsoft.office.outlook", "Outlook", "mail")
        )
    }
}
