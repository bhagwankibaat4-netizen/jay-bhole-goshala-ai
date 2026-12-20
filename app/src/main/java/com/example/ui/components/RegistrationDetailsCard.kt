package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.AppLanguage
import com.example.core.GosalaBrand
import com.example.core.str
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.Golden
import com.example.ui.theme.SoftGoldTint
import com.example.ui.theme.SoftGreenTint

/**
 * Clean bilingual information card displaying the official Society Registration
 * and the existing Gaushala Registration as two strictly separate sections.
 */
@Composable
fun SocietyAndGaushalaRegistrationCard(
    language: AppLanguage,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    testTag: String = "official_registration_card"
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, Golden.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (compact) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 30.dp else 34.dp)
                        .clip(CircleShape)
                        .background(SoftGreenTint),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountBalance,
                        contentDescription = null,
                        tint = ForestGreen,
                        modifier = Modifier.size(if (compact) 16.dp else 18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = str(
                            language,
                            "सोसायटी एवं गौशाला पंजीयन विवरण",
                            "Society & Gaushala Registration"
                        ),
                        style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = ForestGreen
                    )
                    Text(
                        text = str(
                            language,
                            GosalaBrand.SOCIETY_NAME_HI,
                            GosalaBrand.SOCIETY_NAME_EN
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Section 1: Official Society Registration
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SoftGreenTint.copy(alpha = 0.55f),
                border = BorderStroke(0.8.dp, ForestGreen.copy(alpha = 0.2f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = ForestGreen,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = str(
                                language,
                                "आधिकारिक सोसायटी पंजीयन (प्रमाण-पत्र अनुसार)",
                                "Official Society Registration (Per Certificate)"
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = ForestGreen
                        )
                    }
                    RegistrationInfoRow(
                        label = str(language, "पंजीयन क्रमांक", "Registration No."),
                        value = GosalaBrand.SOCIETY_REG_NUMBER,
                        highlight = true
                    )
                    RegistrationInfoRow(
                        label = str(language, "पंजीयन दिनांक", "Registration Date"),
                        value = str(
                            language,
                            GosalaBrand.SOCIETY_REG_DATE_HI,
                            GosalaBrand.SOCIETY_REG_DATE_EN
                        )
                    )
                    if (!compact) {
                        HorizontalDivider(color = ForestGreen.copy(alpha = 0.14f))
                        RegistrationInfoRow(
                            label = str(language, "पंजीयन अधिनियम", "Registered Under"),
                            value = str(
                                language,
                                GosalaBrand.SOCIETY_ACT_HI,
                                GosalaBrand.SOCIETY_ACT_EN
                            )
                        )
                        RegistrationInfoRow(
                            label = str(language, "पंजीयन प्राधिकारी", "Authority"),
                            value = str(
                                language,
                                GosalaBrand.SOCIETY_AUTHORITY_HI,
                                GosalaBrand.SOCIETY_AUTHORITY_EN
                            )
                        )
                        RegistrationInfoRow(
                            label = str(language, "पंजीकृत कार्यालय पता", "Registered Office"),
                            value = str(
                                language,
                                GosalaBrand.SOCIETY_OFFICE_ADDRESS_HI,
                                GosalaBrand.SOCIETY_OFFICE_ADDRESS_EN
                            )
                        )
                    }
                }
            }

            // Section 2: Existing Gaushala Registration (strictly separate)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SoftGoldTint.copy(alpha = 0.65f),
                border = BorderStroke(0.8.dp, Golden.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = str(
                            language,
                            "पूर्व गौशाला पंजीयन एवं वास्तविक संचालन पता",
                            "Gaushala Registration & Operational Address"
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    RegistrationInfoRow(
                        label = str(language, "गौशाला पंजीयन क्र.", "Gaushala Reg. No."),
                        value = GosalaBrand.GAUSHALA_REG_NUMBER,
                        highlight = true
                    )
                    RegistrationInfoRow(
                        label = str(language, "पूर्व पंजीयन दिनांक", "Existing Reg. Date"),
                        value = GosalaBrand.GAUSHALA_REG_DATE
                    )
                    RegistrationInfoRow(
                        label = str(language, "पिन कोड", "PIN Code"),
                        value = GosalaBrand.GAUSHALA_PIN_CODE
                    )
                    RegistrationInfoRow(
                        label = str(language, "वास्तविक संचालन पता", "Operational Address"),
                        value = str(language, GosalaBrand.ADDRESS_HI, GosalaBrand.ADDRESS_EN)
                    )
                }
            }
        }
    }
}

@Composable
private fun RegistrationInfoRow(
    label: String,
    value: String,
    highlight: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.42f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium,
            color = if (highlight) ForestGreen else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.58f)
        )
    }
}
