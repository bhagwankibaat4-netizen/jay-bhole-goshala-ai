package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.GosalaBrand

data class SamitiRegistrationField(
    val label: String,
    val value: String
)

data class SamitiRuleItem(
    val number: Int,
    val title: String,
    val summary: String,
    val points: List<String>,
    val icon: ImageVector
)

object SamitiRulesContent {
    const val PAGE_TITLE = "समिति के नियम एवं कानून"
    const val PAGE_SUBTITLE = "जय भोले गौशाला समिति • सेवा, संरक्षण व पारदर्शिता नियमावली"
    const val REGISTRATION_SECTION_TITLE = "समिति पंजीयन विवरण"
    const val PLACEHOLDER_VALUE = "[यहाँ बाद में भरेंगे]"

    val registrationFields: List<SamitiRegistrationField> = listOf(
        SamitiRegistrationField(label = "पंजीयन क्रमांक", value = PLACEHOLDER_VALUE),
        SamitiRegistrationField(label = "पंजीयन दिनांक", value = PLACEHOLDER_VALUE),
        SamitiRegistrationField(label = "पंजीयन कार्यालय", value = PLACEHOLDER_VALUE),
        SamitiRegistrationField(label = "समिति का पूरा पता", value = PLACEHOLDER_VALUE)
    )

    val rules: List<SamitiRuleItem> = listOf(
        SamitiRuleItem(
            number = 1,
            title = "1. समिति का उद्देश्य और गौसेवा का महत्व",
            summary = "गौमाता व बेसहारा गौवंश की निःस्वार्थ सेवा, जीवन रक्षा और भारतीय गौ-संस्कृति का संरक्षण समिति का मूल संकल्प है।",
            points = listOf(
                "समिति का प्रमुख उद्देश्य निराश्रित, घायल, वृद्ध एवं असहाय गौवंश को सुरक्षित आश्रय, पोषण और स्नेहपूर्ण देखभाल प्रदान करना है।",
                "गौसेवा को केवल धार्मिक भावना नहीं बल्कि जीव-दया, पर्यावरण संतुलन और सामाजिक उत्तरदायित्व के रूप में संचालित किया जाएगा।",
                "समिति किसी भी व्यावसायिक शोषण से दूर रहते हुए पूर्णतः सेवा, करुणा और पारदर्शी जन-सहयोग के सिद्धांत पर कार्य करेगी।"
            ),
            icon = Icons.Default.Favorite
        ),
        SamitiRuleItem(
            number = 2,
            title = "2. गौमाता और अन्य गौवंश की सुरक्षा एवं देखभाल",
            summary = "गौशाला में आश्रित प्रत्येक गाय, बछड़े, नंदी एवं अन्य गौवंश की जीवन-रक्षा और सम्मानजनक देखभाल अनिवार्य है।",
            points = listOf(
                "प्रत्येक गौवंश को सुरक्षित, शांत और तनाव-मुक्त वातावरण उपलब्ध कराया जाएगा तथा नियमित निगरानी रखी जाएगी।",
                "गर्भवती गायों, नवजात बछड़ों, दुधारू और वृद्ध गौवंश की आवश्यकतानुसार अलग-अलग देखभाल व पोषण सुनिश्चित किया जाएगा।",
                "प्रत्येक पशु का पहचान विवरण (टैग/QR कोड व स्वास्थ्य अभिलेख) नियमित रूप से अद्यतन रखा जाएगा।"
            ),
            icon = Icons.Default.Pets
        ),
        SamitiRuleItem(
            number = 3,
            title = "3. प्रतिदिन पर्याप्त चारा, स्वच्छ पानी और उचित आवास की व्यवस्था",
            summary = "गौवंश को प्रतिदिन समय पर संतुलित आहार, ताज़ा पेयजल और मौसम से सुरक्षित आवास मिलना मूलभूत अधिकार है।",
            points = listOf(
                "प्रत्येक पशु को उम्र व शारीरिक आवश्यकता के अनुसार हरा चारा, सूखा भूसा, दाना और खनिज मिश्रण निर्धारित समय पर दिया जाएगा।",
                "खेलियों व नांद में दिन भर स्वच्छ एवं ताज़ा पेयजल की निरंतर उपलब्धता सुनिश्चित की जाएगी।",
                "गर्मी, सर्दी और वर्षा से बचाव हेतु हवादार टीन शेड, मजबूत फर्श, उचित प्रकाश तथा पर्याप्त स्थान की व्यवस्था रखी जाएगी।"
            ),
            icon = Icons.Default.Restaurant
        ),
        SamitiRuleItem(
            number = 4,
            title = "4. बीमार, घायल और कमजोर पशुओं का पशु चिकित्सक से उपचार",
            summary = "अस्वस्थ या दुर्घटनाग्रस्त गौवंश का समय पर पंजीकृत पशु चिकित्सक द्वारा वैज्ञानिक उपचार आवश्यक होगा।",
            points = listOf(
                "किसी भी पशु के बीमार, लंगड़े, घायल या कमज़ोर दिखने पर तुरंत योग्य पशु चिकित्सक (Veterinary Doctor) को सूचित कर उपचार प्रारंभ कराया जाएगा।",
                "नियमित टीकाकरण, कृमिनाशक (डीवर्मिंग), ड्रेसिंग और निर्धारित औषधियों का पूरा विवरण स्वास्थ्य रजिस्टर व ऐप में दर्ज किया जाएगा।",
                "पशु चिकित्सक के परामर्श के बिना किसी भी अप्रमाणित दवा या खतरनाक उपचार का प्रयोग पूरी तरह वर्जित रहेगा।"
            ),
            icon = Icons.Default.LocalHospital
        ),
        SamitiRuleItem(
            number = 5,
            title = "5. नए पशुओं के लिए स्वास्थ्य जांच और अलग रखने की व्यवस्था",
            summary = "संक्रमण से अन्य गौवंश को सुरक्षित रखने के लिए नए आए पशुओं का क्वारंटीन (पृथक आवास) अनिवार्य है।",
            points = listOf(
                "गौशाला में लाए गए प्रत्येक नए गौवंश का आगमन के समय प्रारंभिक स्वास्थ्य परीक्षण और रिकॉर्ड प्रविष्टि की जाएगी।",
                "नए पशु को कम से कम निर्धारित क्वारंटीन अवधि तक स्वस्थ गौवंश से अलग बाड़े में रखकर संक्रमण या संक्रामक रोग की जांच की जाएगी।",
                "पशु चिकित्सक की स्वीकृति और आवश्यक टीकाकरण के बाद ही नए पशु को मुख्य झुंड में सम्मिलित किया जाएगा।"
            ),
            icon = Icons.Default.HealthAndSafety
        ),
        SamitiRuleItem(
            number = 6,
            title = "6. गौशाला की साफ-सफाई, गोबर प्रबंधन और स्वच्छता",
            summary = "स्वच्छ गौशाला से ही रोग-मुक्त गौवंश, शुद्ध वातावरण और जैविक संसाधनों का सदुपयोग संभव है।",
            points = listOf(
                "गौ-शेड, बाड़ों, नांद और जल स्रोतों की प्रतिदिन नियमित सफाई, धुलाई और आवश्यकतानुसार कीटाणुनाशन किया जाएगा।",
                "गोबर और गोमूत्र का वैज्ञानिक ढंग से संग्रहण कर कम्पोस्ट खाद, गोबर गैस या पर्यावरण-अनुकूल उपयोग के लिए प्रबंधन किया जाएगा।",
                "गंदा पानी जमा न हो इसके लिए सुचारू जल निकासी व्यवस्था व दुर्गंध नियंत्रण पर विशेष ध्यान दिया जाएगा।"
            ),
            icon = Icons.Default.CleaningServices
        ),
        SamitiRuleItem(
            number = 7,
            title = "7. अध्यक्ष, उपाध्यक्ष, सचिव, कोषाध्यक्ष और समिति के सदस्यों के कर्तव्य, अधिकार एवं जिम्मेदारियाँ",
            summary = "प्रत्येक पदाधिकारी एवं सदस्य अपने वैधानिक अधिकारों व जिम्मेदारियों का निर्वहन ईमानदारी, पारदर्शिता और सेवा-भाव से करेंगे।",
            points = listOf(
                "अध्यक्ष के अधिकार व जिम्मेदारियाँ: समिति की बैठकों की अध्यक्षता करना, आवश्यकता पड़ने पर आपात बैठक आहूत करना, अनुशासन व नीतिगत निर्णय लेना, बराबर मत होने पर निर्णायक मत देना तथा सभी प्रकल्पों का समन्वय करना।",
                "उपाध्यक्ष के अधिकार व जिम्मेदारियाँ: अध्यक्ष की अनुपस्थिति में उनके समस्त दायित्वों का निर्वहन करना, कार्यों की निगरानी करना और गौशाला प्रकल्पों में सक्रिय सहयोग देना।",
                "सचिव के अधिकार व जिम्मेदारियाँ: बैठकों की सूचना जारी करना, एजेंडा व कार्यवाही लिखना, आधिकारिक अभिलेख व पत्राचार प्रमाणित कर सुरक्षित रखना तथा समिति के निर्णयों को लागू कराना।",
                "कोषाध्यक्ष के अधिकार व जिम्मेदारियाँ: दान, चंदा, बैंक खाते, रसीदें व व्यय वाउचर संभालना, अनियमित व्यय पर रोक लगाने हेतु आपत्ति दर्ज करना और नियमित वित्तीय विवरण प्रस्तुत करना।",
                "समिति सदस्यों के अधिकार व जिम्मेदारियाँ: बैठक में विचार व मत रखना, आय-व्यय व कार्यवाही विवरण देखने की माँग करना, गौशाला निरीक्षण करना तथा सौंपे गए सेवा कार्यों को निष्ठा से पूरा करना।"
            ),
            icon = Icons.Default.Groups
        ),
        SamitiRuleItem(
            number = 8,
            title = "8. समिति की बैठक, निर्णय और कार्यवाही का रिकॉर्ड",
            summary = "समिति के समस्त सामूहिक निर्णय निर्धारित बैठक प्रक्रिया और लिखित कार्यवाही रजिस्टर के माध्यम से किए जाएंगे।",
            points = listOf(
                "समिति की नियमित मासिक/त्रैमासिक बैठक तथा आवश्यकतानुसार आपात बैठक पूर्व सूचना देकर आयोजित की जाएगी।",
                "निर्णय बहुमत एवं सर्वसम्मति के आधार पर लिए जाएंगे और प्रमुख प्रस्तावों को कार्यवाही पंजी (Minutes Book) में दर्ज किया जाएगा।",
                "कार्यवाही विवरण पर अध्यक्ष, सचिव तथा उपस्थित सदस्यों के हस्ताक्षर सुरक्षित रखे जाएंगे ताकि भविष्य में स्पष्ट प्रमाण उपलब्ध रहे।"
            ),
            icon = Icons.AutoMirrored.Filled.FactCheck
        ),
        SamitiRuleItem(
            number = 9,
            title = "9. दान, चंदा और आर्थिक लेन-देन में पारदर्शिता",
            summary = "गौसेवा के नाम पर प्राप्त प्रत्येक रुपये का उपयोग केवल गौशाला हित में पूर्ण पारदर्शिता के साथ किया जाएगा।",
            points = listOf(
                "नकद, UPI अथवा ऑनलाइन माध्यम से प्राप्त प्रत्येक दान की क्रमांकित रसीद (कागज या डिजिटल ऐप द्वारा) दानदाता को उपलब्ध कराई जाएगी।",
                "दान की राशि को बिना देरी के समिति के अधिकृत खाते/रजिस्टर में दर्ज किया जाएगा और किसी व्यक्तिगत खाते का दुरुपयोग नहीं होगा।",
                "निर्माण, चारा क्रय और चिकित्सा जैसे बड़े व्ययों के लिए समिति की पूर्व स्वीकृति एवं कोटेशन/बिल प्रणाली अपनाई जाएगी।"
            ),
            icon = Icons.AutoMirrored.Filled.ReceiptLong
        ),
        SamitiRuleItem(
            number = 10,
            title = "10. आय-व्यय का रिकॉर्ड और नियमानुसार ऑडिट",
            summary = "वित्तीय शुचिता बनाए रखने हेतु सभी आय-व्यय खातों का नियमित मिलान और वार्षिक ऑडिट अनिवार्य है।",
            points = listOf(
                "प्रतिदिन व मासिक आधार पर आय-व्यय पंजी, बैंक पासबुक, बिल और वाउचर व्यवस्थित रूप से संधारित किए जाएंगे।",
                "प्रत्येक वित्तीय वर्ष की समाप्ति पर योग्य लेखापरीक्षक (Auditor) या लागू नियमों के अनुसार खातों का ऑडिट कराया जाएगा।",
                "वार्षिक आय-व्यय एवं ऑडिट रिपोर्ट को समिति की आम बैठक में प्रस्तुत कर स्वीकृत किया जाएगा और लागू कानून के तहत आवश्यक विवरण दाखिल किया जाएगा।"
            ),
            icon = Icons.Default.Assessment
        ),
        SamitiRuleItem(
            number = 11,
            title = "11. कर्मचारियों, सेवकों और स्वयंसेवकों के कर्तव्य",
            summary = "गौशाला में कार्यरत प्रत्येक कर्मचारी और स्वयंसेवक को करुणा, समयबद्धता और स्वच्छ आचरण का पालन करना होगा।",
            points = listOf(
                "कर्मचारियों की दैनिक उपस्थिति, चारा वितरण, सफाई और पशु देखभाल के समय का ईमानदारी से पालन करना आवश्यक होगा।",
                "गौशाला परिसर में नशा, धूम्रपान, अभद्र भाषा या कार्य में किसी भी प्रकार की लापरवाही सख्त रूप से निषिद्ध रहेगी।",
                "स्वयंसेवक केवल समिति प्रबंधन के निर्देशानुसार सेवा कार्य करेंगे और किसी भी पशु के साथ अनावश्यक छेड़छाड़ नहीं करेंगे।"
            ),
            icon = Icons.Default.Badge
        ),
        SamitiRuleItem(
            number = 12,
            title = "12. गौशाला में आने वाले आगंतुकों के नियम",
            summary = "आगंतुकों का स्वागत है, किंतु गौवंश की शांति और सुरक्षा के लिए परिसर के नियमों का पालन अनिवार्य है।",
            points = listOf(
                "आगंतुकों को निर्धारित दर्शन/भ्रमण समय के भीतर ही प्रवेश मिलेगा और प्रवेश रजिस्टर/डिजिटल प्रविष्टि दर्ज करनी होगी।",
                "गौशाला कर्मचारियों की अनुमति के बिना किसी भी पशु को बाहरी खाद्य सामग्री, प्लास्टिक की थैलियाँ, सड़ा हुआ या हानिकारक भोजन देना सख्त मना है।",
                "परिसर में शोर मचाना, पशुओं को डराना, बिना अनुमति बाड़ों में प्रवेश करना या व्यावसायिक फोटोग्राफी/वीडियो बनाना प्रतिबंधित रहेगा।"
            ),
            icon = Icons.Default.VerifiedUser
        ),
        SamitiRuleItem(
            number = 13,
            title = "13. गौवंश के हस्तांतरण और संरक्षण संबंधी नियम",
            summary = "किसी भी गौवंश का हस्तांतरण या सुपुर्दगी केवल संरक्षण की पुष्टि और विधिक प्रक्रिया के बाद ही की जा सकेगी।",
            points = listOf(
                "समिति किसी भी गौवंश को अवैध व्यापार, वध या शोषण के उद्देश्य से किसी को भी नहीं सौंपेगी।",
                "गौ-पालन या गोद देने की स्थिति में आवेदक का पहचान सत्यापन, पालन क्षमता की जांच, लिखित शपथ-पत्र और समिति की औपचारिक स्वीकृति अनिवार्य होगी।",
                "हस्तांतरण संबंधी प्रत्येक विवरण लागू सरकारी नियमों के अनुरूप रजिस्टर में सुरक्षित रखा जाएगा और समय-समय पर स्थिति की जांच की जा सकेगी।"
            ),
            icon = Icons.Default.SwapHoriz
        ),
        SamitiRuleItem(
            number = 14,
            title = "14. पशुओं के साथ क्रूरता, मारपीट, भूखा-प्यासा रखने और लापरवाही पर रोक",
            summary = "गौवंश के प्रति किसी भी प्रकार की हिंसा, उपेक्षा या क्रूर व्यवहार के विरुद्ध शून्य-सहिष्णुता (Zero Tolerance) नीति लागू रहेगी।",
            points = listOf(
                "किसी भी पशु को लाठी-डंडे से पीटना, डराना, छोटा या कष्टदायक बंधन लगाना, या ज़बरदस्ती कार्य कराना पूर्णतः अपराध व निषिद्ध माना जाएगा।",
                "पशु को जानबूझकर या लापरवाही से भूखा-प्यासा रखना तथा समय पर उपचार न कराना गंभीर अनुशासनहीनता मानी जाएगी।",
                "ऐसा कृत्य करने वाले कर्मचारी, सदस्य या बाहरी व्यक्ति के विरुद्ध तत्काल कठोर अनुशासनात्मक कार्रवाई और लागू कानून के तहत विधिक रिपोर्ट की जाएगी।"
            ),
            icon = Icons.Default.Shield
        ),
        SamitiRuleItem(
            number = 15,
            title = "15. शिकायत निवारण और अनुशासन व्यवस्था",
            summary = "किसी भी अनियमितता, दुर्व्यवहार या सेवा संबंधी शिकायत की निष्पक्ष सुनवाई और समयबद्ध समाधान सुनिश्चित किया जाएगा।",
            points = listOf(
                "कर्मचारी, दानदाता, सदस्य या आगंतुक अपनी शिकायत लिखित रूप में अध्यक्ष/सचिव अथवा अधिकृत शिकायत पंजी के माध्यम से दर्ज करा सकेंगे।",
                "प्राप्त शिकायत की जांच समिति द्वारा निष्पक्षता से कर निर्धारित समय में उचित सुधार और लिखित समाधान दिया जाएगा।",
                "नियमों का उल्लंघन, वित्तीय अनियमितता या अनुशासनहीनता सिद्ध होने पर चेतावनी, पद-निलंबन या सदस्यता/सेवा समाप्ति की कार्रवाई की जा सकेगी।"
            ),
            icon = Icons.Default.ReportProblem
        ),
        SamitiRuleItem(
            number = 16,
            title = "16. आपातकालीन चिकित्सा और सुरक्षा व्यवस्था",
            summary = "प्राकृतिक आपदा, आग, दुर्घटना या अचानक बीमारी जैसी आपात स्थितियों के लिए त्वरित बचाव योजना तैयार रखी जाएगी।",
            points = listOf(
                "गौशाला परिसर में प्राथमिक पशु चिकित्सा किट, आवश्यक जीवन-रक्षक दवाइयाँ, अग्निशमन यंत्र व रेत-पानी की व्यवस्था सदैव सक्रिय रखी जाएगी।",
                "नजदीकी पशु चिकित्सक, पशु एम्बुलेंस, अग्निशमन केंद्र, पुलिस व समिति पदाधिकारियों के आपात संपर्क नंबर प्रमुख स्थान पर प्रदर्शित किए जाएंगे।",
                "रात्रि चौकीदारी, सीसीटीवी/प्रकाश व्यवस्था, बाड़बंदी और बाढ़ या भीषण मौसम से बचाव के लिए विशेष सतर्कता बरती जाएगी।"
            ),
            icon = Icons.Default.Emergency
        ),
        SamitiRuleItem(
            number = 17,
            title = "17. पशु क्रूरता निवारण अधिनियम, पशु कल्याण संबंधी लागू नियमों और अन्य लागू सरकारी कानूनों का पालन",
            summary = "समिति के सभी कार्य भारत सरकार व राज्य सरकार के लागू कानूनों एवं वैधानिक दिशानिर्देशों के अधीन संचालित होंगे।",
            points = listOf(
                "समिति अपने समस्त संचालन में पशु क्रूरता निवारण अधिनियम, 1960 (Prevention of Cruelty to Animals Act), राज्य गौसेवा/गौवंश संरक्षण अधिनियम एवं पशु कल्याण से जुड़े सभी लागू नियमों का पूर्ण पालन करेगी।",
                "समिति पंजीयन कानून, आयकर/लेखा नियम, स्थानीय निकाय व श्रम/सुरक्षा संबंधी लागू सरकारी प्रावधानों के अनुरूप ही अभिलेख और रिपोर्टिंग की जाएगी।",
                "किसी भी नियम की व्याख्या में विधिक स्पष्टता या आधिकारिक पुष्टि आवश्यक होने पर सक्षम प्राधिकारी व लागू कानून के प्रावधान ही सर्वोपरि माने जाएंगे।"
            ),
            icon = Icons.Default.Gavel
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SamitiRulesDialog(
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("samiti_rules_dialog"),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = SamitiRulesContent.PAGE_TITLE,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("samiti_rules_topbar_title")
                                )
                                Text(
                                    text = GosalaBrand.NAME_HI,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("samiti_rules_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "वापस जाएँ"
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                            .testTag("samiti_rules_list"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 14.dp,
                            bottom = 28.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Devotional & Official Header Card
                        item(key = "samiti_rules_header") {
                            SamitiRulesHeaderCard()
                        }

                        // Separate Registration Details Card (exact placeholders preserved)
                        item(key = "samiti_registration_details") {
                            SamitiRegistrationDetailsCard()
                        }

                        // Rules Section Divider Heading
                        item(key = "samiti_rules_section_title") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Rule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "गौशाला संचालन के विस्तृत नियम एवं कानून (1 से 17)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        // All 17 Detailed Rules Cards
                        items(
                            items = SamitiRulesContent.rules,
                            key = { "samiti_rule_${it.number}" }
                        ) { rule ->
                            SamitiRuleCard(rule = rule)
                        }

                        // Legal & Institutional Footer + Back Button
                        item(key = "samiti_rules_footer") {
                            SamitiRulesFooterCard(onDismiss = onDismiss)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SamitiRulesHeaderCard() {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GosalaOfficialLogo(
                    size = 56.dp,
                    innerPadding = 3.dp,
                    borderWidth = 1.5.dp,
                    testTag = "samiti_rules_logo"
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = GosalaBrand.NAME_HI,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = SamitiRulesContent.PAGE_SUBTITLE,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "गौमाता की सेवा, अनुशासित संचालन, पारदर्शी लेखा-जोखा और लागू सरकारी कानूनों के पालन हेतु समिति के 17 मुख्य नियम।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun SamitiRegistrationDetailsCard() {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        ),
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("samiti_registration_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountBalance,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column {
                    Text(
                        text = SamitiRulesContent.REGISTRATION_SECTION_TITLE,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "आधिकारिक पंजीयन प्रविष्टि (प्रारूप)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SamitiRulesContent.registrationFields.forEachIndexed { index, field ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "${field.label}:",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(0.46f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = field.value,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.weight(0.54f)
                            )
                        }
                        if (index < SamitiRulesContent.registrationFields.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
                        }
                    }
                }
            }

            Text(
                text = "नोट: उपरोक्त पंजीयन विवरण आधिकारिक प्रमाण-पत्र व कार्यालय अभिलेखों की पुष्टि के उपरांत समिति द्वारा भरे जाएंगे।",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SamitiRuleCard(rule: SamitiRuleItem) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("samiti_rule_card_${rule.number}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = rule.number.toString().padStart(2, '0'),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = rule.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = rule.summary,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Icon(
                    imageVector = rule.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rule.points.forEach { point ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = point,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SamitiRulesFooterCard(onDismiss: () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "विधिक एवं प्रशासनिक टिप्पणी",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = "ये नियम ${GosalaBrand.NAME_HI} के आंतरिक अनुशासन, पारदर्शिता और गौसेवा संचालन हेतु प्रस्तुत हैं तथा समिति के वास्तविक पंजीकृत उपनियमों (Registered Bylaws) व लागू सरकारी कानूनों के अनुरूप सत्यापन के अधीन रहेंगे। किसी भी विधिक अंतर की स्थिति में पंजीकृत उपनियम और सक्षम कानून ही मान्य होंगे।",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("samiti_rules_footer_back_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "वापस जाएँ",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
