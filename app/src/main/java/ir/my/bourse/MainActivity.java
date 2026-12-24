package ir.my.bourse;
import android.app.*; import android.os.Bundle; import android.view.View; import android.widget.*;
import org.json.*; import java.io.*; import java.net.*; import java.util.*; import java.time.LocalDate;

public class MainActivity extends Activity {
  EditText name; TextView out;
  static final String API = "https://cdn.tsetmc.com/api/";

  public void onCreate(Bundle b) {
    super.onCreate(b);
    LinearLayout l = new LinearLayout(this); l.setOrientation(1); l.setPadding(32,32,32,32);
    l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    name = new EditText(this); name.setHint("نماد (مثلاً فولاد)"); name.setSingleLine(); l.addView(name);
    for (final boolean weekly : new boolean[]{false, true}) {
      Button x = new Button(this); x.setText(weekly ? "تحلیل هفتگی" : "تحلیل روزانه");
      x.setOnClickListener(v -> run(name.getText().toString().trim(), weekly)); l.addView(x);
    }
    out = new TextView(this); out.setTextSize(18); l.addView(out);
    ScrollView s = new ScrollView(this); s.setFitsSystemWindows(true); s.addView(l); setContentView(s);
  }

  void run(String n, boolean weekly) {
    if (n.isEmpty()) return;
    out.setText("در حال دریافت...");
    new Thread(() -> {
      String r;
      try { r = analyze(n, weekly); } catch (Exception e) { r = "خطا: " + e.getMessage(); }
      final String t = r; runOnUiThread(() -> out.setText(t));
    }).start();
  }

  JSONObject get(String path) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
    c.setRequestProperty("User-Agent", "Mozilla/5.0"); c.setConnectTimeout(20000); c.setReadTimeout(30000);
    try (Scanner s = new Scanner(c.getInputStream(), "UTF-8")) { return new JSONObject(s.useDelimiter("\\A").next()); }
  }

  static String norm(String s) { return s.replace('ي','ی').replace('ك','ک').trim(); }

  String analyze(String n, boolean weekly) throws Exception {
    JSONArray f = get("Instrument/GetInstrumentSearch/" + URLEncoder.encode(norm(n), "UTF-8").replace("+","%20")).getJSONArray("instrumentSearch");
    String code = null;
    for (int i = 0; i < f.length(); i++)
      if (norm(f.getJSONObject(i).getString("lVal18AFC")).equals(norm(n))) {
        code = f.getJSONObject(i).getString("insCode");
        if (f.getJSONObject(i).optInt("lastDate") == 1) break;
      }
    if (code == null) return "نماد پیدا نشد";

    JSONArray a = get("ClosingPrice/GetClosingPriceDailyList/" + code + "/0").getJSONArray("closingPriceDaily");
    List<double[]> raw = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject d = a.getJSONObject(i);
      if (d.getDouble("zTotTran") > 0)
        raw.add(new double[]{d.getInt("dEven"), d.getDouble("pClosing"), d.getDouble("qTotTran5J"), d.getDouble("priceYesterday")});
    }
    raw.sort((x, y) -> Double.compare(y[0], x[0]));
    double k = 1;
    for (int i = 1; i < raw.size(); i++) {   // تعدیل قیمت
      double y = raw.get(i-1)[3], old = raw.get(i)[1];
      if (y > 0 && old > 0) k *= y / old;
      adjusted.put((int) raw.get(i)[0], old * k);
    }
    Collections.reverse(raw);
    List<Double> p = new ArrayList<>(), v = new ArrayList<>();
    long last = -1; int days = 0;
    for (double[] d : raw) {
      int e = (int) d[0];
      double price = adjusted.containsKey(e) ? adjusted.get(e) : d[1];
      long w = Math.floorDiv(LocalDate.of(e/10000, e/100%100, e%100).toEpochDay() - 2, 7);
      if (weekly && w == last) {
        int j = p.size()-1; days++;
        p.set(j, price); v.set(j, v.get(j) + (d[2] - v.get(j)) / days);
      } else { p.add(price); v.add(d[2]); days = 1; }
      last = w;
    }
    adjusted.clear();
    int m = p.size();
    if (m < 40) return "سابقه برای تحلیل کافی نیست";

    int green = 0, win = 0, up = 0, total = 0;
    for (int i = 35; i < m - 1; i++) {   // آزمایش روی گذشته
      boolean rose = p.get(i+1) > p.get(i);
      total++; if (rose) up++;
      if (score(p, v, i) >= 4) { green++; if (rose) win++; }
    }
    int s = score(p, v, m-1);
    String res = s >= 4 ? "🟢 سرمایه‌گذاری کن" : s >= 2 ? "🟡 صبر کن" : "🔴 سرمایه‌گذاری نکن";
    res += "\n\nامتیاز: " + s + " از 5";
    res += "\nآخرین معامله (میلادی): " + (int) raw.get(raw.size()-1)[0];
    res += "\nRSI: " + Math.round(rsi(p, m-1));
    res += "\n" + (p.get(m-1) > avg(p, m-1, 20) ? "قیمت بالای میانگین ۲۰" : "قیمت زیر میانگین ۲۰");
    res += "\n\nآزمایش گذشته:";
    res += green > 0 ? "\nاز " + green + " بار سبز، " + (100*win/green) + "٪ دورهٔ بعد بالا رفت." : "\nموردی نبود.";
    res += "\nدر کل دوره‌ها: " + (100*up/Math.max(total,1)) + "٪ بالا رفت.";
    res += "\n\nاین نتیجه تضمین سود نیست.";
    return res;
  }

  final Map<Integer, Double> adjusted = new java.util.concurrent.ConcurrentHashMap<>();

  static double avg(List<Double> x, int i, int n) { double s = 0; for (int j = i-n+1; j <= i; j++) s += x.get(j); return s / n; }

  static double rsi(List<Double> p, int i) {
    double g = 0, l = 0;
    for (int j = i-13; j <= i; j++) { double d = p.get(j) - p.get(j-1); if (d > 0) g += d; else l -= d; }
    return g + l == 0 ? 50 : 100 * g / (g + l);
  }

  static int score(List<Double> p, List<Double> v, int i) {
    double e12 = p.get(0), e26 = p.get(0), sig = 0, macd = 0;
    for (int j = 1; j <= i; j++) {
      e12 += (p.get(j) - e12) * 2/13; e26 += (p.get(j) - e26) * 2/27;
      macd = e12 - e26; sig += (macd - sig) * 0.2;
    }
    int s = 0;
    if (p.get(i) > avg(p, i, 20)) s++;
    if (avg(p, i, 5) > avg(p, i, 20)) s++;
    double r = rsi(p, i);
    if (r >= 50 && r <= 70) s++;
    if (macd > sig) s++;
    if (v.get(i) > avg(v, i, 20) && p.get(i) > p.get(i-1)) s++;
    return s;
  }
}
