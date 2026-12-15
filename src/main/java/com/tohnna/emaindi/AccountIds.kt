package com.tohnna.emaindi

/** Turns what a person types into the account ids we store (phone numbers). */
object AccountIds {

    /** Used when someone types a number without a country code. */
    const val DEFAULT_COUNTRY_CODE = "91"

    /** What an emaindi account QR code holds: "emaindi:" followed by the phone number (same as the website). */
    const val QR_PREFIX = "emaindi:"

    /** What the emaindi website's login QR code holds: "emaindi-web:" followed by a one-time session id. */
    const val WEB_QR_PREFIX = "emaindi-web:"

    /** Account ids are phone numbers: digits with an optional + in front. */
    val AccountIdPattern = Regex("^\\+?[0-9]{6,15}$")

    /** Session ids from the website: letters, digits, - and _ only. */
    val WebSessionPattern = Regex("^[A-Za-z0-9_-]{16,64}$")

    /**
     * The account ids a typed number could mean, best guess first.
     * "9876543210"      -> "+919876543210", then "9876543210"
     * "+44 7911 123456" -> "+447911123456"
     * "0720072208"      -> "0720072208"   (test accounts have no country code)
     */
    fun candidates(typed: String): List<String> {
        val text = typed.trim()
        val digits = text.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) return emptyList()

        val list = mutableListOf<String>()
        if (text.startsWith("+")) {
            list += "+$digits"
        } else {
            if (digits.length == 10 && digits[0] in '6'..'9') list += "+$DEFAULT_COUNTRY_CODE$digits"
            if (digits.length > 10) list += "+$digits"       // country code typed without the +
            list += digits
        }
        return list.distinct()
    }

    /** "+919876543210" -> "+91 98765 43210" (only for the common India format; otherwise unchanged). */
    fun pretty(id: String): String {
        val m = Regex("^\\+91(\\d{5})(\\d{5})$").matchEntire(id) ?: return id
        return "+91 ${m.groupValues[1]} ${m.groupValues[2]}"
    }
}
