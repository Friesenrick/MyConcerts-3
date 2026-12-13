package de.myconcerts.app

import android.os.Bundle
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import android.location.Geocoder
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

data class Concert(val id: Long, val artist: String, val place: String, val date: String, val venue: String, val sourceUrl: String = "", val lat: Double = 0.0, val lon: Double = 0.0)
private val bg = Color(0xFF101216)
private val panel = Color(0xFF1B1F26)
private val blue = Color(0xFF3988F5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("concerts", MODE_PRIVATE)
        fun load(): List<Concert> = runCatching {
            val a = JSONArray(prefs.getString("items", "[]"))
            (0 until a.length()).map { i -> a.getJSONObject(i).let { Concert(it.getLong("id"), it.getString("artist"), it.getString("place"), it.getString("date"), it.getString("venue"), it.optString("sourceUrl", ""), it.optDouble("lat", 0.0), it.optDouble("lon", 0.0)) } }
        }.getOrDefault(emptyList())
        setContent {
            var concerts by remember { mutableStateOf(load()) }
            var tab by remember { mutableStateOf(0) }
            var showForm by remember { mutableStateOf(false) }
            var query by remember { mutableStateOf("") }
            var importUser by remember { mutableStateOf("") }
            var apiKey by remember { mutableStateOf("") }
            var importing by remember { mutableStateOf(false) }
            var importMessage by remember { mutableStateOf("") }
            fun persist(items: List<Concert>) {
                val a = JSONArray()
                items.forEach { c -> a.put(JSONObject().put("id",c.id).put("artist",c.artist).put("place",c.place).put("date",c.date).put("venue",c.venue).put("sourceUrl",c.sourceUrl).put("lat",c.lat).put("lon",c.lon)) }
                prefs.edit().putString("items",a.toString()).apply()
                concerts = items
            }
            MaterialTheme(colorScheme = darkColorScheme(primary=blue, background=bg, surface=panel)) {
                Surface(Modifier.fillMaxSize(), color=bg) {
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        Text("My Concerts", style=MaterialTheme.typography.headlineMedium, fontWeight=FontWeight.Bold)
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf("Übersicht","Meine Konzerte","Suche","Import","Karte","Statistik").forEachIndexed { i, label ->
                                FilterChip(selected=tab==i, onClick={tab=i}, label={Text(label)})
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        when(tab) {
                            0 -> {
                                Text("${concerts.size} Konzert${if(concerts.size==1) "" else "e"} gespeichert", color=Color.LightGray)
                                Spacer(Modifier.height(12.dp))
                                concerts.sortedByDescending { it.date }.firstOrNull()?.let { c ->
                                    Card(colors=CardDefaults.cardColors(containerColor=panel), modifier=Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(16.dp)) { Text("Letztes Konzert", color=Color.Gray); Text(c.artist, style=MaterialTheme.typography.titleLarge); Text("${c.date} · ${c.place}"); Text(c.venue) }
                                    }
                                }
                            }
                            1,2 -> {
                                if(tab==2) OutlinedTextField(query,{query=it},label={Text("Artist, Ort oder Venue suchen")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                                val filtered=concerts.filter { listOf(it.artist,it.place,it.venue).any { s->s.contains(query,true) } }.sortedByDescending { it.date }
                                LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                    items(filtered, key={it.id}) { c ->
                                        Card(colors=CardDefaults.cardColors(containerColor=panel), modifier=Modifier.fillMaxWidth()) {
                                            Row(Modifier.padding(14.dp), horizontalArrangement=Arrangement.SpaceBetween) {
                                                Column(Modifier.weight(1f)) { Text(c.artist, fontWeight=FontWeight.Bold); Text("${c.place} · ${c.date}", color=Color.LightGray); Text(c.venue); if(c.sourceUrl.isNotBlank()) Text("Quelle: setlist.fm", color=blue, modifier=Modifier.clickable { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(c.sourceUrl))) }) }
                                                Column {
                                                    IconButton(onClick={addConcertToCalendar(c)}) { Icon(Icons.Default.Event, "In Google Kalender übernehmen", tint=blue) }
                                                    IconButton(onClick={persist(concerts.filterNot { it.id==c.id })}) { Icon(Icons.Default.Delete, "Löschen", tint=Color.LightGray) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            4 -> ConcertMap(concerts)
                            5 -> ConcertStatistics(concerts)
                            3 -> SetlistImportPanel(importUser, { importUser=it }, apiKey, { apiKey=it }, importing, importMessage, {
                                if (importUser.isBlank() || apiKey.isBlank()) { importMessage="Bitte setlist.fm-Benutzername und API-Key eingeben." }
                                else {
                                    importing=true; importMessage="Import wird gestartet …"
                                    Thread {
                                        try {
                                            val encodedUser=URLEncoder.encode(importUser.trim(), "UTF-8")
                                            val url=URL("https://api.setlist.fm/rest/1.0/user/$encodedUser/attended?p=1")
                                            val conn=(url.openConnection() as HttpURLConnection).apply {
                                                requestMethod="GET"; connectTimeout=15000; readTimeout=20000
                                                setRequestProperty("Accept","application/json")
                                                setRequestProperty("x-api-key",apiKey.trim())
                                                setRequestProperty("Accept-Language","de")
                                            }
                                            val code=conn.responseCode
                                            if(code !in 200..299) throw Exception(when(code){401,403->"API-Key ungültig oder Zugriff verweigert (HTTP $code).";404->"Benutzer nicht gefunden (HTTP 404).";429->"Zu viele Anfragen. Bitte später erneut versuchen.";else->"setlist.fm antwortet mit HTTP $code."})
                                            val body=conn.inputStream.bufferedReader().use { it.readText() }
                                            conn.disconnect()
                                            val root=JSONObject(body); val arr=root.optJSONArray("setlist") ?: JSONArray()
                                            val imported=mutableListOf<Concert>()
                                            for(i in 0 until arr.length()) {
                                                val item=arr.getJSONObject(i); val artist=item.optJSONObject("artist")?.optString("name","") ?: ""
                                                val venueObj=item.optJSONObject("venue"); val venue=venueObj?.optString("name","") ?: ""
                                                val city=venueObj?.optJSONObject("city")
                                                val place=city?.optString("name","")?.takeIf{it.isNotBlank()} ?: "Unbekannter Ort"
                                                val rawDate=item.optString("eventDate","")
                                                val date=runCatching { SimpleDateFormat("dd-MM-yyyy",Locale.GERMANY).parse(rawDate)?.let{SimpleDateFormat("dd.MM.yyyy",Locale.GERMANY).format(it)} ?: rawDate }.getOrDefault(rawDate)
                                                val sid=item.optString("id","")
                                                if(artist.isNotBlank() && venue.isNotBlank() && date.isNotBlank()) imported.add(Concert(("setlistfm:"+sid).hashCode().toLong().let{if(it<0)-it else it},artist,place,date,venue,item.optString("url", "")))
                                            }
                                            runOnUiThread {
                                                val existing=concerts.map{it.id}.toSet(); val fresh=imported.filter{it.id !in existing}
                                                persist(concerts+fresh); importing=false
                                                importMessage="${fresh.size} Konzert(e) importiert. ${imported.size-fresh.size} Duplikat(e) übersprungen. Importiert wurde Seite 1 von setlist.fm."
                                            }
                                        } catch(e:Exception) { runOnUiThread { importing=false; importMessage=e.message ?: "Import fehlgeschlagen." } }
                                    }.start()
                                }
                            })
                        }
                        Spacer(Modifier.weight(1f))
                        Button(onClick={showForm=true}, modifier=Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Konzert erfassen") }
                    }
                    if(showForm) ConcertForm(onDismiss={showForm=false}, onSave={ c -> persist(concerts + c); showForm=false })
                }
            }
        }
    }

    private fun addConcertToCalendar(concert: Concert) {
        val parsedDate = listOf("dd.MM.yyyy", "yyyy-MM-dd").firstNotNullOfOrNull { pattern ->
            runCatching {
                SimpleDateFormat(pattern, Locale.GERMANY).apply { isLenient = false }.parse(concert.date)
            }.getOrNull()
        }
        if (parsedDate == null) {
            Toast.makeText(this, "Das Konzertdatum ist nicht lesbar. Bitte TT.MM.JJJJ verwenden.", Toast.LENGTH_LONG).show()
            return
        }
        val calendar = Calendar.getInstance().apply {
            time = parsedDate
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val begin = calendar.timeInMillis
        calendar.add(Calendar.DAY_OF_YEAR, 1)
        val end = calendar.timeInMillis
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, concert.artist)
            putExtra(CalendarContract.Events.EVENT_LOCATION, "${concert.venue}, ${concert.place}")
            putExtra(CalendarContract.Events.DESCRIPTION, "Konzert erfasst mit My Concerts")
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        }
        try { startActivity(intent) }
        catch (_: Exception) { Toast.makeText(this, "Keine Kalender-App zum Eintragen gefunden.", Toast.LENGTH_LONG).show() }
    }
}

@Composable
private fun ConcertForm(onDismiss:()->Unit, onSave:(Concert)->Unit) {
    var artist by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var venue by remember { mutableStateOf("") }
    val valid=artist.isNotBlank() && place.isNotBlank() && date.isNotBlank() && venue.isNotBlank()
    AlertDialog(onDismissRequest=onDismiss, title={Text("Konzert erfassen")}, text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(artist,{artist=it},label={Text("Artist *")},singleLine=true)
            OutlinedTextField(place,{place=it},label={Text("Ort *")},singleLine=true)
            OutlinedTextField(date,{date=it},label={Text("Datum * (TT.MM.JJJJ)")},singleLine=true)
            OutlinedTextField(venue,{venue=it},label={Text("Venue *")},singleLine=true)
        }
    }, confirmButton={ TextButton(onClick={onSave(Concert(System.currentTimeMillis(),artist.trim(),place.trim(),date.trim(),venue.trim()))}, enabled=valid){Text("Speichern")} }, dismissButton={TextButton(onClick=onDismiss){Text("Abbrechen")}})
}

@Composable
private fun ConcertMap(concerts: List<Concert>) {
    val context = LocalContext.current
    var mapped by remember { mutableStateOf(concerts) }
    var status by remember { mutableStateOf("Orte werden lokal ermittelt …") }
    LaunchedEffect(concerts) {
        val geocoder = Geocoder(context, Locale.getDefault())
        mapped = concerts.map { c ->
            if (c.lat != 0.0 && c.lon != 0.0) c else {
                val address = "${c.venue}, ${c.place}"
                val point = runCatching { geocoder.getFromLocationName(address, 1)?.firstOrNull() }.getOrNull()
                if (point != null) c.copy(lat=point.latitude, lon=point.longitude) else c
            }
        }
        val count = mapped.count { it.lat != 0.0 && it.lon != 0.0 }
        status = "$count von ${concerts.size} Konzerten auf der Karte gefunden."
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("Deine Konzertorte", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold)
        Text(status, color=Color.LightGray, style=MaterialTheme.typography.bodySmall)
        if (mapped.any { it.lat != 0.0 && it.lon != 0.0 }) {
            val points = mapped.filter { it.lat != 0.0 && it.lon != 0.0 }.joinToString(",") { "[${it.lat},${it.lon},${JSONObject.quote(it.artist + " · " + it.venue + " · " + it.date)}]" }
            val html = """<!doctype html><html><head><meta name='viewport' content='width=device-width, initial-scale=1'><link rel='stylesheet' href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css'/><script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js'></script><style>html,body,#map{height:100%;margin:0;background:#101216}</style></head><body><div id='map'></div><script>var pts=[$points];var map=L.map('map').setView(pts.length?[pts[0][0],pts[0][1]]:[48.2,16.37],pts.length?5:4);L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{attribution:'© OpenStreetMap'}).addTo(map);var bounds=[];pts.forEach(p=>{L.marker([p[0],p[1]]).addTo(map).bindPopup(p[2]);bounds.push([p[0],p[1]])});if(bounds.length>1)map.fitBounds(bounds,{padding:[20,20]});</script></body></html>"""
            AndroidView(factory={ ctx -> WebView(ctx).apply { settings.javaScriptEnabled=true; webViewClient=WebViewClient(); loadDataWithBaseURL("https://www.openstreetmap.org",html,"text/html","UTF-8",null) } }, modifier=Modifier.fillMaxWidth().weight(1f))
        } else {
            Text("Noch keine Orte gefunden. Prüfe, ob Ort und Venue vollständig angegeben sind.", color=Color.Gray)
        }
        Text("Kartenmaterial © OpenStreetMap · Die Ortsbestimmung erfolgt über den Geocoder deines Android-Geräts.", color=Color.Gray, style=MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ConcertStatistics(concerts: List<Concert>) {
    val years = concerts.mapNotNull { c -> Regex("(\\d{4})$").find(c.date)?.groupValues?.get(1)?.toIntOrNull() }.groupingBy { it }.eachCount().toSortedMap()
    val artists = concerts.groupingBy { it.artist }.eachCount().entries.sortedByDescending { it.value }.take(8)
    val places = concerts.map { it.place }.distinct().size
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("Deine Konzertstatistik", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            StatTile("Konzerte", concerts.size.toString(), Modifier.weight(1f))
            StatTile("Artists", concerts.map { it.artist }.distinct().size.toString(), Modifier.weight(1f))
            StatTile("Orte", places.toString(), Modifier.weight(1f))
        }
        
Text("Konzerte pro Jahr", fontWeight = FontWeight.SemiBold)

if (years.isEmpty()) {
    Text(
        "Noch keine auswertbaren Datumsangaben.",
        color = Color.Gray
    )
} else {
    val yearEntries = years.entries
        .sortedBy { it.key }
        .takeLast(10)

    Row(
        Modifier
            .fillMaxWidth()
            .height(170.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.Bottom
    ) {
        val max = (yearEntries.maxOfOrNull { it.value } ?: 1)
            .coerceAtLeast(1)
            .toFloat()

        yearEntries.forEach { entry ->
            val year = entry.key
            val count = entry.value

            Column(
                Modifier.weight(1f),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom
            ) {
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.LightGray
                )

                Box(
                    Modifier
                        .fillMaxWidth()
                        .height((110f * count / max).coerceAtLeast(5f).dp)
                        .background(blue, MaterialTheme.shapes.small)
                )

                Text(
                    year.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
            }
        }
    }
}

Text("Meistgesehene Artists", fontWeight = FontWeight.SemiBold)

        artists.forEachIndexed { index, item ->
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) { Text("${index+1}. ${item.key}"); Text("${item.value}×", color=Color.LightGray) }
                Box(Modifier.fillMaxWidth().height(7.dp).background(panel, MaterialTheme.shapes.small)) {
                    Box(Modifier.fillMaxWidth(item.value.toFloat()/(artists.firstOrNull()?.value ?: 1)).fillMaxHeight().background(blue, MaterialTheme.shapes.small))
                }
            }
        }
        if (concerts.isEmpty()) Text("Importiere deine setlist.fm-Historie oder erfasse Konzerte, um Statistiken zu sehen.", color=Color.Gray)
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, colors=CardDefaults.cardColors(containerColor=panel)) {
        Column(Modifier.padding(12.dp)) { Text(value, style=MaterialTheme.typography.headlineSmall, fontWeight=FontWeight.Bold); Text(label, color=Color.Gray, style=MaterialTheme.typography.labelSmall) }
    }
}

@Composable
private fun SetlistImportPanel(user:String, onUser:(String)->Unit, key:String, onKey:(String)->Unit, loading:Boolean, message:String, onImport:()->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("Import von setlist.fm", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold)
        Text("Importiert Konzerte, die du in deinem setlist.fm-Profil als besucht markiert hast.", color=Color.LightGray)
        OutlinedTextField(user,onUser,label={Text("setlist.fm-Benutzername")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedTextField(key,onKey,label={Text("API-Key")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        Button(onClick=onImport, enabled=!loading && user.isNotBlank() && key.isNotBlank(), modifier=Modifier.fillMaxWidth()) {
            if(loading) CircularProgressIndicator(modifier=Modifier.size(18.dp), strokeWidth=2.dp) else Icon(Icons.Default.Download, null)
            Spacer(Modifier.width(8.dp)); Text(if(loading) "Importiere …" else "Besuchte Konzerte importieren")
        }
        if(message.isNotBlank()) Text(message, color=Color.LightGray)
        Text("Du benötigst einen kostenlosen API-Key von setlist.fm. Die App fragt nur deine als besucht markierten Konzerte ab. Bereits vorhandene Einträge werden anhand der Setlist-ID übersprungen.", style=MaterialTheme.typography.bodySmall, color=Color.Gray)
        Text("API-Key kostenlos beantragen: https://www.setlist.fm/settings/api", style=MaterialTheme.typography.bodySmall, color=Color.Gray)
        Text("Datenquelle: setlist.fm · Die Konzertkarten enthalten den jeweiligen Quellenlink.", style=MaterialTheme.typography.bodySmall, color=Color.Gray)
    }
}
