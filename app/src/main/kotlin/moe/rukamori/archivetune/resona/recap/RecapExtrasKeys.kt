/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import androidx.datastore.preferences.core.booleanPreferencesKey

// Switches in Einstellungen > Extras, all on at first.

/** The recap next to the same period a year earlier. */
val RecapComparisonKey = booleanPreferencesKey("resona_recap_comparison")

/** Trading cards of the year. */
val RecapCardsKey = booleanPreferencesKey("resona_recap_cards")

/** The top songs as a till receipt. */
val RecapReceiptKey = booleanPreferencesKey("resona_recap_receipt")
