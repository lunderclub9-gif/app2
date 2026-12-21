package com.example.config

/**
 * Configuration centralisée de la plateforme COMPANY GUARD.
 * Même projet Supabase que l'application Windows (voir SupabaseConfig.cs).
 * Seule la clé publishable (publique, protégée par RLS) est embarquée.
 * Aucune clé secrète / service_role / mot de passe base de données ici.
 * Pour migrer de serveur : remplacer projectUrl et publishableKey, puis publier une nouvelle version.
 */
object CloudConfig {
    const val projectUrl = "https://frmgxhcvtnugbbeubmck.supabase.co"
    const val publishableKey = "sb_publishable_olDsfOZGw88ryNGNRnMDKw_49kULGyL"
    const val documentsBucket = "company-documents"

    val authBase: String get() = "$projectUrl/auth/v1"
    val restBase: String get() = "$projectUrl/rest/v1"
    val storageBase: String get() = "$projectUrl/storage/v1"
}
