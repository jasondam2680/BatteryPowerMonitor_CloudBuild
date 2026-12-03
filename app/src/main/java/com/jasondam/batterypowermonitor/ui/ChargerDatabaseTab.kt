package com.jasondam.batterypowermonitor.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.data.ChargerCatalogRepository
import com.jasondam.batterypowermonitor.domain.*

// ============================================================================
// TAB 2: THƯ VIỆN TRA CỨU CỦ SẠC & NGUỒN TEARDOWN (P2: Dark Mode, i18n, >=12sp)
// ============================================================================

const val BRAND_ALL_KEY = "__ALL__"

@Composable
fun ChargerDatabaseTab(
    selectedBrand: String,
    onBrandChange: (String) -> Unit,
    referenceCharger: ChargerSpecProfile,
    onSelectCharger: (ChargerSpecProfile) -> Unit,
) {
    val colors = LocalBpmColors.current
    val context = LocalContext.current
    val brandAllLabel = stringResource(R.string.brand_all)
    val brandKeys = listOf(
        BRAND_ALL_KEY, "Apple", "Baseus", "Belkin", "Xiaomi",
        "Anker", "Samsung", "Cuktech", "Ugreen", "Nothing"
    )
    val filteredChargers = remember(selectedBrand) {
        if (selectedBrand == BRAND_ALL_KEY) ChargerCatalogRepository.chargers
        else ChargerCatalogRepository.chargers.filter { it.brand == selectedBrand }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            AquaSkeuoCard(specularAccent = colors.accentBlue) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(R.string.catalog_note_title),
                        color = colors.accentBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.catalog_note_body),
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                brandKeys.forEach { key ->
                    AquaSegmentButton(
                        text = if (key == BRAND_ALL_KEY) brandAllLabel else key,
                        isSelected = selectedBrand == key,
                        accentColor = Color(0xFF0284C7),
                        onClick = { onBrandChange(key) }
                    )
                }
            }
        }

        items(filteredChargers) { item ->
            val isSelected = item.modelCode == referenceCharger.modelCode
            ChargerDetailSpecCard(
                charger = item,
                isSelected = isSelected,
                onClick = { onSelectCharger(item) },
                onOpenSource = { openExternalUrl(context, item.sourceUrl) }
            )
        }
    }
}

@Composable
fun ChargerDetailSpecCard(
    charger: ChargerSpecProfile,
    isSelected: Boolean,
    onClick: () -> Unit,
    onOpenSource: () -> Unit
) {
    val colors = LocalBpmColors.current
    AquaSkeuoCard(
        specularAccent = if (isSelected) colors.accentGreen else Color(charger.accentColorHex),
        onClick = onClick
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CommercialChargerImage(
                    charger = charger,
                    modifier = Modifier.size(86.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${charger.brand.uppercase()} • ${charger.maxPowerW}W MAX",
                            color = Color(charger.accentColorHex),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (isSelected) {
                            Text(
                                text = stringResource(R.string.badge_comparing),
                                color = colors.accentGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    Text(
                        text = charger.productName,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.label_model_code, charger.modelCode),
                        color = colors.accentBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.label_verification, charger.verificationStatus),
                        color = colors.accentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = colors.divider)
            Spacer(modifier = Modifier.height(8.dp))

            SpecRowItem(stringResource(R.string.spec_ports_size), "${charger.portsConfig} (${charger.dimensionsWeight})")
            SpecRowItem(stringResource(R.string.spec_primary_ic), charger.primaryControllerIc)
            SpecRowItem(stringResource(R.string.spec_protocol_ic), charger.protocolChipIc)
            SpecRowItem(stringResource(R.string.spec_power_fet), charger.ganPowerFet)
            SpecRowItem(stringResource(R.string.spec_pdo), charger.pdoProfiles)
            SpecRowItem(stringResource(R.string.spec_pps_avs), charger.ppsOrAvsRange)

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_source, charger.sourceTitle),
                    color = colors.accentBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenSource() }
                )
                Spacer(modifier = Modifier.width(8.dp))
                AquaSegmentButton(
                    text = stringResource(R.string.btn_open_source),
                    isSelected = false,
                    accentColor = Color(0xFF0284C7),
                    onClick = onOpenSource
                )
            }
        }
    }
}

@Composable
fun SpecRowItem(label: String, value: String) {
    val colors = LocalBpmColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.width(155.dp)
        )
        Text(
            text = value,
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun CommercialChargerImage(
    charger: ChargerSpecProfile,
    modifier: Modifier = Modifier
) {
    val colors = LocalBpmColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceMuted)
            .border(1.5.dp, Color(charger.accentColorHex).copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_charger_generic),
                contentDescription = charger.productName,
                colorFilter = ColorFilter.tint(Color(charger.accentColorHex)),
                modifier = Modifier.size(34.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = charger.brand.uppercase(),
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${charger.maxPowerW}W",
                color = Color(charger.accentColorHex),
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
        }
    }
}
