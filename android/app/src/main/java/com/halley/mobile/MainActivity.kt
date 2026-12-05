package com.halley.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScanScheduler.schedule(this)
        setContent { HalleyTheme { DashboardScreen() } }
    }
}

@Composable
private fun HalleyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF7DD3A7),
            background = Color(0xFF0B1220),
            surface = Color(0xFF141E2E),
            secondary = Color(0xFF82A9FF)
        ),
        content = content
    )
}

@Composable
private fun DashboardScreen() {
    var status by remember { mutableStateOf("Henüz veri alınmadı") }
    var latest by remember { mutableStateOf("Günlük tarama planlandı") }

    LaunchedEffect(Unit) {
        try {
            val bars = YahooFinanceClient().dailyBars("THYAO")
            val last = bars.lastOrNull()
            if (last != null) {
                latest = "THYAO kapanış: ${"%.2f".format(last.close)} TL  ·  ${last.date}"
                status = "Yahoo bağlantısı başarılı · ${bars.size} günlük mum"
            } else {
                status = "Yahoo yanıt verdi ancak fiyat verisi bulunamadı"
            }
        } catch (e: Exception) {
            status = "Veri bağlantısı beklemede: ${e.message ?: "bilinmeyen hata"}"
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B1220)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text("HALLEY", color = Color(0xFF7DD3A7), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Swing Trader", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("BIST analiz terminali · Android Edition", color = Color(0xFF9AA8BC), fontSize = 13.sp)
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172438)),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("SİSTEM DURUMU", color = Color(0xFF9AA8BC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(status, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(latest, color = Color(0xFF7DD3A7), fontSize = 13.sp)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricCard("PİYASA", "BIST 100", "Veri bekleniyor", Modifier.weight(1f))
                    MetricCard("TARAMA", "Günlük", "WorkManager", Modifier.weight(1f))
                }
            }
            item {
                Text("İZLEME LİSTESİ", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            items(listOf("THYAO", "ASELS", "TUPRS", "GARAN", "AKBNK")) { ticker ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(ticker, color = Color.White, fontWeight = FontWeight.Bold)
                        Text("Analiz kuyruğunda", color = Color(0xFF9AA8BC), fontSize = 12.sp)
                    }
                }
            }
            item {
                Text(
                    "Bilgi amaçlı analiz aracıdır. Veriler Yahoo Finance üzerinden gelebilir, gecikmeli veya eksik olabilir. Otomatik emir göndermez.",
                    color = Color(0xFF7F8DA3), fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun MetricCard(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = Color(0xFF9AA8BC), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Color(0xFF7F8DA3), fontSize = 10.sp)
        }
    }
}
