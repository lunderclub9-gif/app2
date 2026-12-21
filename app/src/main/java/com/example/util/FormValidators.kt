package com.example.util

import java.util.regex.Pattern

object FormValidators {
    private val EMAIL_PATTERN: Pattern = Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val PHONE_PATTERN: Pattern = Pattern.compile("^[+]?[0-9\\s().-]{7,20}$")

    fun required(value: String, fieldLabel: String): String? {
        return if (value.trim().isEmpty()) "Le champ « $fieldLabel » est obligatoire." else null
    }

    fun email(value: String, isRequired: Boolean = false): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return if (isRequired) "Veuillez saisir une adresse e-mail." else null
        return if (!EMAIL_PATTERN.matcher(trimmed).matches()) {
            "Adresse e-mail invalide (ex. prenom.nom@entreprise.dz)."
        } else null
    }

    fun phone(value: String, isRequired: Boolean = false): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return if (isRequired) "Veuillez saisir un numéro de téléphone." else null
        val digits = trimmed.count { it.isDigit() }
        return if (!PHONE_PATTERN.matcher(trimmed).matches() || digits < 8) {
            "Numéro de téléphone invalide (8 chiffres min., ex. +213 550 12 34 56)."
        } else null
    }

    fun nonNegativeDecimal(value: String, fieldLabel: String, isRequired: Boolean = false): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return if (isRequired) "Le champ « $fieldLabel » est obligatoire." else null
        val num = trimmed.replace(" ", "").replace(",", ".").toDoubleOrNull()
            ?: return "« $fieldLabel » doit être un nombre valide (ex. 12500,50)."
        return if (num < 0.0) "« $fieldLabel » ne peut pas être négatif." else null
    }

    fun positiveDecimal(value: String, fieldLabel: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return "Le champ « $fieldLabel » est obligatoire."
        val num = trimmed.replace(" ", "").replace(",", ".").toDoubleOrNull()
            ?: return "« $fieldLabel » doit être un nombre positif valide."
        return if (num <= 0.0) "« $fieldLabel » doit être strictement supérieur à 0." else null
    }

    fun percentage(value: String, fieldLabel: String, max: Double = 100.0): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val num = trimmed.replace(" ", "").replace(",", ".").toDoubleOrNull()
            ?: return "« $fieldLabel » doit être un pourcentage valide."
        return if (num < 0.0 || num > max) {
            "« $fieldLabel » doit être compris entre 0 et ${max.toInt()} %."
        } else null
    }

    fun year(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val y = trimmed.toIntOrNull() ?: return "Année invalide (ex. 2024)."
        return if (y < 1950 || y > 2035) "Veuillez saisir une année entre 1950 et 2035." else null
    }

    fun nonNegativeInt(value: String, fieldLabel: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val n = trimmed.replace(" ", "").toIntOrNull()
            ?: return "« $fieldLabel » doit être un nombre entier."
        return if (n < 0) "« $fieldLabel » ne peut pas être négatif." else null
    }

    fun dateRange(startDateMs: Long?, endDateMs: Long?, startLabel: String = "date de début", endLabel: String = "date de fin"): String? {
        if (startDateMs != null && endDateMs != null && endDateMs < startDateMs) {
            return "La $endLabel ne peut pas précéder la $startLabel."
        }
        return null
    }

    fun parseDoubleOrZero(raw: String): Double =
        raw.trim().replace(" ", "").replace(",", ".").toDoubleOrNull() ?: 0.0

    fun parseIntOrDefault(raw: String, fallback: Int): Int =
        raw.trim().replace(" ", "").toIntOrNull() ?: fallback
}
