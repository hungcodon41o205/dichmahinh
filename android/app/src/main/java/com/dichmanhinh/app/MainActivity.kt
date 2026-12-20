package com.dichmanhinh.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dichmanhinh.app.model.LanguageOption
import com.dichmanhinh.app.service.SubtitleService
import kotlin.math.roundToInt

private val PinkBgTop = Color(0xFFFFF0F5)
private val PinkBgBottom = Color(0xFFFFE4EE)
private val PinkCardBg = Color(0xFFFFFFFF)
private val PinkBannerBg = Color(0xFFFFE8F0)
private val PinkBorder = Color(0xFFF9C6D7)
private val PinkAccent = Color(0xFFFF6B9A)
private val PinkSoft = Color(0xFFFF8FAB)
private val CocoaText = Color(0xFF6D4C52)
private val MutedCocoa = Color(0xFF9C7A82)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = PinkAccent,
                    background = PinkBgTop,
                    surface = PinkCardBg
                )
            ) {
                KittyTranslatorScreen()
            }
        }
    }
}

@Composable
fun KittyTranslatorScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var sourceLang by remember { mutableStateOf(LanguageOption.ENGLISH) }
    var targetLang by remember { mutableStateOf(LanguageOption.VIETNAMESE) }
    var fontSizeSp by remember { mutableFloatStateOf(18f) }
    var bgAlpha by remember { mutableFloatStateOf(0.82f) }
    var showOriginal by remember { mutableStateOf(true) }
    var preferOnlineSmooth by remember { mutableStateOf(true) }
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Tự động cập nhật ngay vào service đang chạy mỗi khi đổi ngôn ngữ hoặc hiển thị
    LaunchedEffect(sourceLang, targetLang, fontSizeSp, bgAlpha, showOriginal, preferOnlineSmooth) {
        if (SubtitleService.isRunning) {
            val updateIntent = Intent(context, SubtitleService::class.java).apply {
                action = SubtitleService.ACTION_UPDATE_CONFIG
                putExtra(SubtitleService.EXTRA_SOURCE_LANG, sourceLang.name)
                putExtra(SubtitleService.EXTRA_TARGET_LANG, targetLang.name)
                putExtra(SubtitleService.EXTRA_FONT_SIZE, fontSizeSp)
                putExtra(SubtitleService.EXTRA_ALPHA, bgAlpha)
                putExtra(SubtitleService.EXTRA_SHOW_ORIGINAL, showOriginal)
                putExtra(SubtitleService.EXTRA_PREFER_ONLINE, preferOnlineSmooth)
            }
            context.startService(updateIntent)
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(context, SubtitleService::class.java).apply {
                putExtra(SubtitleService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(SubtitleService.EXTRA_RESULT_DATA, result.data)
                putExtra(SubtitleService.EXTRA_SOURCE_LANG, sourceLang.name)
                putExtra(SubtitleService.EXTRA_TARGET_LANG, targetLang.name)
                putExtra(SubtitleService.EXTRA_FONT_SIZE, fontSizeSp)
                putExtra(SubtitleService.EXTRA_ALPHA, bgAlpha)
                putExtra(SubtitleService.EXTRA_SHOW_ORIGINAL, showOriginal)
                putExtra(SubtitleService.EXTRA_PREFER_ONLINE, preferOnlineSmooth)
            }
            ContextCompat.startForegroundService(context, serviceIntent)
            (context as? Activity)?.moveTaskToBack(true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(PinkBgTop, PinkBgBottom)))
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header matching Hello Kitty pastel aesthetic
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Kiity Dịch Thuật",
                    color = CocoaText,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "🎀", fontSize = 20.sp)
            }
            Image(
                painter = painterResource(id = R.drawable.kitty_icon),
                contentDescription = "Kiity Icon",
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(2.dp, PinkBorder, CircleShape)
            )
        }

        // Cute Kitty Banner Card (like image 2)
        Card(
            colors = CardDefaults.cardColors(containerColor = PinkBannerBg),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.5.dp, PinkBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = R.drawable.kitty_icon),
                    contentDescription = null,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(4.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Dịch phụ đề màn hình siêu cute 🎀",
                        color = CocoaText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "Hỗ trợ Tiếng Anh, Trung, Nhật, Hàn, Việt",
                        color = MutedCocoa,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // 1. Language Card
        Card(
            colors = CardDefaults.cardColors(containerColor = PinkCardBg),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.5.dp, PinkBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "🎀 1. Chọn ngôn ngữ",
                    color = PinkAccent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )

                KittyLanguageDropdown(
                    label = "Ngôn ngữ trên màn hình",
                    selected = sourceLang,
                    onSelect = { sourceLang = it }
                )

                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = {
                            val tmp = sourceLang
                            sourceLang = targetLang
                            targetLang = tmp
                        },
                        modifier = Modifier
                            .background(PinkBannerBg, CircleShape)
                            .border(1.dp, PinkBorder, CircleShape)
                            .size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SwapHoriz,
                            contentDescription = "Đảo ngôn ngữ",
                            tint = PinkAccent
                        )
                    }
                }

                KittyLanguageDropdown(
                    label = "Dịch sang",
                    selected = targetLang,
                    onSelect = { targetLang = it }
                )
            }
        }

        // 2. Display & Mode Settings Card
        Card(
            colors = CardDefaults.cardColors(containerColor = PinkCardBg),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.5.dp, PinkBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "🎀 2. Tùy chỉnh phụ đề nổi",
                    color = PinkAccent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )

                Text(
                    text = "Cỡ chữ: ${fontSizeSp.roundToInt()} sp",
                    color = CocoaText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Slider(
                    value = fontSizeSp,
                    onValueChange = { fontSizeSp = it },
                    valueRange = 14f..30f,
                    colors = SliderDefaults.colors(
                        thumbColor = PinkAccent,
                        activeTrackColor = PinkSoft,
                        inactiveTrackColor = PinkBannerBg
                    )
                )

                Text(
                    text = "Độ mờ nền: ${(bgAlpha * 100).roundToInt()}%",
                    color = CocoaText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Slider(
                    value = bgAlpha,
                    onValueChange = { bgAlpha = it },
                    valueRange = 0.4f..0.95f,
                    colors = SliderDefaults.colors(
                        thumbColor = PinkAccent,
                        activeTrackColor = PinkSoft,
                        inactiveTrackColor = PinkBannerBg
                    )
                )

                val switchColors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = PinkAccent,
                    uncheckedThumbColor = PinkSoft,
                    uncheckedTrackColor = PinkBannerBg,
                    uncheckedBorderColor = PinkBorder
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Hiện cả chữ gốc phía trên",
                        color = CocoaText,
                        fontSize = 14.sp
                    )
                    Switch(
                        checked = showOriginal,
                        onCheckedChange = { showOriginal = it },
                        colors = switchColors
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Dịch mượt tự nhiên (Online + Offline)",
                            color = CocoaText,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Tự động dự phòng Offline khi mất mạng",
                            color = MutedCocoa,
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = preferOnlineSmooth,
                        onCheckedChange = { preferOnlineSmooth = it },
                        colors = switchColors
                    )
                }
            }
        }

        // 3. Overlay Permission Card
        Card(
            colors = CardDefaults.cardColors(containerColor = PinkCardBg),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.5.dp, PinkBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "🎀 3. Quyền hiển thị nổi",
                        color = PinkAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = if (hasOverlayPermission) {
                            "Đã cấp quyền hiển thị trên ứng dụng khác"
                        } else {
                            "Bật quyền để hiện bong bóng Kiity & phụ đề"
                        },
                        color = MutedCocoa,
                        fontSize = 13.sp
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                if (hasOverlayPermission) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF22C55E),
                        modifier = Modifier.size(28.dp)
                    )
                } else {
                    Button(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PinkAccent),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Cấp quyền", color = Color.White)
                    }
                }
            }
        }

        // Primary Start Button
        Button(
            onClick = {
                if (!Settings.canDrawOverlays(context)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                } else {
                    val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                        as MediaProjectionManager
                    mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PinkAccent,
                contentColor = Color.White
            )
        ) {
            Icon(imageVector = Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "BẮT ĐẦU DỊCH MÀN HÌNH",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun KittyLanguageDropdown(
    label: String,
    selected: LanguageOption,
    onSelect: (LanguageOption) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column {
        Text(
            text = label,
            color = MutedCocoa,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.2.dp, PinkBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFFFFF8FA),
                    contentColor = CocoaText
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selected.displayName,
                        color = CocoaText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(text = "▼", color = PinkAccent, fontSize = 12.sp)
                }
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(Color.White)
            ) {
                LanguageOption.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.displayName,
                                color = CocoaText,
                                fontSize = 16.sp
                            )
                        },
                        onClick = {
                            onSelect(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}
