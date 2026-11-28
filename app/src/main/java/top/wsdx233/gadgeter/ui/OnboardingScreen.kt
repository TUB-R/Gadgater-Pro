package top.wsdx233.gadgeter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// First-launch onboarding: 3 intro pages + language selection.
// Pages are bilingual; the final choice is applied per-app and
// remembered, so the intro never shows again.
@Composable
fun OnboardingScreen(
    onFinish: (lang: String) -> Unit
) {
    val pages = listOf(
        Triple(
            "Gadgater Pro",
            "向目标 APK 无痛注入 Frida Gadget。\nInject Frida Gadget into any APK — no root needed.",
            "🛠"
        ),
        Triple(
            "统一 Gadget 库",
            "内置 arm64 gadget、远程下载、本地导入，\n全部收纳于应用内私有库，零存储权限。\n\nBuilt-in, downloaded and imported gadgets live in one private library — no storage permission required.",
            "📚"
        ),
        Triple(
            "自动对齐与签名",
            "重打包自动完成 zipalign（arsc 4字节 / so 16KB页对齐）\n与 v1+v2+v3 签名，安装即成功。\n\nRepacking handles zipalign and full re-signing automatically.",
            "✅"
        )
    )

    val pagerState = rememberPagerState(pageCount = { pages.size + 1 })
    val scope = rememberCoroutineScope()
    var chosenLang by remember { mutableStateOf<String?>(null) }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f)
            ) { page ->
                if (page < pages.size) {
                    val (title, body, emoji) = pages[page]
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(emoji, fontSize = 64.sp)
                        Spacer(modifier = Modifier.height(24.dp))
                        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            body,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 22.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    // Final page: language selection
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("🌐", fontSize = 64.sp)
                        Spacer(modifier = Modifier.height(24.dp))
                        Text(
                            "选择语言 / Choose Language",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(28.dp))
                        Button(
                            onClick = { chosenLang = "zh" },
                            modifier = Modifier.fillMaxWidth(0.6f).height(52.dp)
                        ) {
                            Text(if (chosenLang == "zh") "中文 ✓" else "中文", fontSize = 17.sp)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { chosenLang = "en" },
                            modifier = Modifier.fillMaxWidth(0.6f).height(52.dp)
                        ) {
                            Text(if (chosenLang == "en") "English ✓" else "English", fontSize = 17.sp)
                        }
                        Spacer(modifier = Modifier.height(28.dp))
                        Button(
                            onClick = { onFinish(chosenLang ?: "zh") },
                            enabled = chosenLang != null,
                            modifier = Modifier.fillMaxWidth(0.6f).height(52.dp)
                        ) {
                            Text("开始 / Get Started", fontSize = 16.sp)
                        }
                        if (chosenLang == null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "请先选择语言 / pick a language first",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Page indicator + next button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(pages.size + 1) { i ->
                        val active = pagerState.currentPage == i
                        Box(
                            modifier = Modifier
                                .size(if (active) 10.dp else 8.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (pagerState.currentPage < pages.size) {
                    Button(onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        }
                    }) {
                        Text(if (pagerState.currentPage == 0) "下一步 / Next" else "继续 / Next")
                    }
                }
            }
        }
    }
}
