package com.example.core

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

enum class AppLanguage(val code: String, val label: String) {
    HINDI("hi", "हिंदी"),
    ENGLISH("en", "English")
}

enum class AppThemeMode {
    LIGHT, DARK, SYSTEM
}

val LocalAppLanguage = compositionLocalOf { AppLanguage.HINDI }

@Composable
fun str(hi: String, en: String): String {
    return if (LocalAppLanguage.current == AppLanguage.HINDI) hi else en
}

fun str(lang: AppLanguage, hi: String, en: String): String {
    return if (lang == AppLanguage.HINDI) hi else en
}

object GosalaBrand {
    const val NAME_HI = "जय भोले गौशाला समिति"
    const val NAME_EN = "Jay Bhole Gosala Samiti"
    const val MAIN_SLOGAN_HI_1 = "महादेव की कृपा, गौमाता की सेवा।"
    const val MAIN_SLOGAN_HI_2 = "बेसहारा गौवंश का सहारा बनना ही हमारा संकल्प है।"
    const val MAIN_SLOGAN_EN = "Grace of Mahadev, Service to Gaumata — Supporting destitute cattle is our solemn pledge."
    const val SUPPORTING_SLOGAN_HI = "गौ सेवा • जीव रक्षा • समाज सेवा"
    const val SUPPORTING_SLOGAN_EN = "Cow Care • Animal Protection • Social Service"
    // Actual Operational Gaushala Address (dashboards, profiles, contact info & future receipts)
    const val ADDRESS_HI = "ग्राम मेहदोरा, तहसील पोरसा, विकासखंड पोरसा, जिला मुरैना, मध्य प्रदेश – 476115."
    const val ADDRESS_EN = "Village Mehdora, Tehsil Porsa, Block Porsa, District Morena, Madhya Pradesh – 476115."
    const val SHORT_ADDRESS_HI = "मेहदोरा, पोरसा, मुरैना (म. प्र.) – 476115"
    const val SHORT_ADDRESS_EN = "Mehdora, Porsa, Morena (M.P.) – 476115"

    // Official Society Registration Details (kept strictly separate from operational address & existing Gaushala registration)
    const val SOCIETY_NAME_HI = "जय भोले गौशाला समिति"
    const val SOCIETY_NAME_EN = "Jay Bhole Goshala Samiti"
    const val SOCIETY_REG_NUMBER = "02/44/01/28749/26"
    const val SOCIETY_REG_DATE_HI = "16/12/2026"
    const val SOCIETY_REG_DATE_EN = "16/12/2026"
    const val SOCIETY_ACT_HI = "मध्यप्रदेश सोसायटी रजिस्ट्रीकरण अधिनियम, 1973 (क्रमांक 44 सन् 1973)"
    const val SOCIETY_ACT_EN = "Madhya Pradesh Society Registration Act, 1973 (Act No. 44 of 1973)"
    const val SOCIETY_AUTHORITY_HI = "सोसायटियों के रजिस्ट्रार, मध्य प्रदेश"
    const val SOCIETY_AUTHORITY_EN = "Registrar of Societies, Madhya Pradesh"
    // Registered Office Address exactly as printed on the official society registration certificate
    const val SOCIETY_OFFICE_ADDRESS_HI = "27 मजरा बाबू सिंह का पूरा ग्राम मेहदोरा बुधारा पोरसा, तहसील मुरैना, जिला मुरैना, मध्य प्रदेश।"
    const val SOCIETY_OFFICE_ADDRESS_EN = "27 Majra Babu Singh Ka Pura, Village Mehdora, Budhara, Porsa, Tehsil Morena, District Morena, Madhya Pradesh."

    // Existing Gaushala Registration Details (preserved separately — never replaced with Society Reg. No.)
    const val GAUSHALA_REG_NUMBER = "2404"
    const val GAUSHALA_REG_DATE = "21/04/2022"
    const val GAUSHALA_PIN_CODE = "476115"
}
