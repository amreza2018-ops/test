package ir.my.bourse;
import android.app.*; import android.content.Context; import android.graphics.*; import android.os.Bundle;
import android.view.View; import android.view.inputmethod.InputMethodManager; import android.widget.*;
import org.json.*; import java.net.*; import java.util.*; import java.time.LocalDate;

public class MainActivity extends Activity {
  EditText name; TextView out; Chart chart;
  static final String API = "https://cdn.tsetmc.com/api/";

  public void onCreate(Bundle b) {
    super.onCreate(b);
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(32,32,32,32);
    l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    name = new EditText(this); name.setHint("نماد (مثلاً فولاد)"); name.setSingleLine(); l.addView(name);
    for (final boolean weekly : new boolean[]{false, true}) {
      Button x = new Button(this); x.setText(weekly ? "تحلیل هفتگی" : "تحلیل روزانه");
      x.setOnClickListener(v -> {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
        run(name.getText().toString().trim(), weekly);
      });
      l.addView(x);
    }
    out = new TextView(this); out.setTextSize(18); l.addView(out);
    chart = new Chart(this);
    l.addView(chart, new LinearLayout.LayoutParams(-1, (int)(260 * getResources().getDisplayMetrics().density)));
    ScrollView s = new ScrollView(this); s.setFitsSystemWindows(true); s.addView(l); setContentView(s);
  }

  void run(String n, boolean weekly) {
    if (n.isEmpty()) return;
    out.setText("در حال دریافت..."); chart.show(null, 0, 0);
    new Thread(() -> {
      try {
        List<double[]> bars = load(n, weekly);
        runOnUiThread(() -> analyze(bars, weekly));
      } catch (Exception e) {
        runOnUiThread(() -> out.setText("خطا: " + e.getMessage()));
      }
    }).start();
  }

  JSONObject get(String path) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
    c.setRequestProperty("User-Agent", "Mozilla/5.0"); c.setConnectTimeout(20000); c.setReadTimeout(30000);
    try (Scanner s = new Scanner(c.getInputStream(), "UTF-8")) { return new JSONObject(s.useDelimiter("\\A").next()); }
  }

  static String norm(String s) { return s.replace('ي','ی').replace('ك','ک').trim(); }

  // خروجی هر ردیف: تاریخ، پایانی، حجم، دیروز، بیشترین، کمترین
  List<double[]> load(String n, boolean weekly) throws Exception {
    JSONArray f = get("Instrument/GetInstrumentSearch/" + URLEncoder.encode(norm(n), "UTF-8").replace("+","%20")).getJSONArray("instrumentSearch");
    String code = null;
    for (int i = 0; i < f.length(); i++) {
      JSONObject o = f.getJSONObject(i);
      if (norm(o.getString("lVal18AFC")).equals(norm(n))) {
        code = o.getString("insCode");
        if (o.optInt("lastDate") == 1) break;
      }
    }
    if (code == null) throw new Exception("نماد پیدا نشد");
    JSONArray a = get("ClosingPrice/GetClosingPriceDailyList/" + code + "/0").getJSONArray("closingPriceDaily");
    List<double[]> raw = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject d = a.getJSONObject(i);
      if (d.getDouble("zTotTran") > 0)
        raw.add(new double[]{d.getInt("dEven"), d.getDouble("pClosing"), d.getDouble("qTotTran5J"),
          d.getDouble("priceYesterday"), d.getDouble("priceMax"), d.getDouble("priceMin")});
    }
    raw.sort((x, y) -> Double.compare(y[0], x[0]));
    double k = 1;
    for (int i = 1; i < raw.size(); i++) {   // تعدیل قیمت
      double[] d = raw.get(i);
      double y = raw.get(i-1)[3];
      if (y > 0 && d[1] > 0) k *= y / d[1];
      d[1] *= k; d[4] *= k; d[5] *= k;
    }
    Collections.reverse(raw);
    if (!weekly) return raw;
    List<double[]> w = new ArrayList<>();
    long last = 0; int days = 0;
    for (double[] d : raw) {
      int e = (int) d[0];
      long week = Math.floorDiv(LocalDate.of(e/10000, e/100%100, e%100).toEpochDay() - 2, 7);
      if (!w.isEmpty() && week == last) {
        double[] t = w.get(w.size()-1); days++;
        t[0] = d[0]; t[1] = d[1]; t[2] += (d[2] - t[2]) / days;
        t[4] = Math.max(t[4], d[4]); t[5] = Math.min(t[5], d[5]);
      } else { w.add(d.clone()); days = 1; }
      last = week;
    }
    return w;
  }

  void analyze(List<double[]> bars, boolean weekly) {
    int m = bars.size();
    if (m < 40) { out.setText("سابقه برای تحلیل کافی نیست"); return; }
    List<Double> p = new ArrayList<>(), v = new ArrayList<>();
    for (double[] d : bars) { p.add(d[1]); v.add(d[2]); }
    double hi = 0, lo = Double.MAX_VALUE;
    for (int i = m-11; i < m-1; i++) { hi = Math.max(hi, bars.get(i)[4]); lo = Math.min(lo, bars.get(i)[5]); }
    int green = 0, win = 0, up = 0, total = 0;
    for (int i = 35; i < m - 1; i++) {   // آزمایش روی گذشته
      boolean rose = p.get(i+1) > p.get(i);
      total++; if (rose) up++;
      if (score(p, v, i) >= 4) { green++; if (rose) win++; }
    }
    int s = score(p, v, m-1);
    double price = p.get(m-1);
    String r = price < lo ? "🔴 حمایت شکسته؛ خرید نکن"
      : s >= 4 ? "🟢 سرمایه‌گذاری کن" : s >= 2 ? "🟡 صبر کن" : "🔴 سرمایه‌گذاری نکن";
    r += "\nامتیاز: " + s + " از 5   |   RSI: " + Math.round(rsi(p, m-1));
    r += "\nقیمت پایانی: " + num(price);
    r += "\n\nمقاومت: " + num(hi) + "\nحمایت: " + num(lo);
    r += "\nورود: بسته شدن بالای " + num(hi) + " با حجم زیاد";
    r += "\nحد ضرر: زیر " + num(lo) + " (" + Math.round(100 * (hi - lo) / hi) + "٪ پایین‌تر از ورود)";
    r += "\nهدف احتمالی: " + num(hi + (hi - lo));
    r += "\n\nآزمایش گذشته: " + (green > 0 ? "از " + green + " سبز، " + (100*win/green) + "٪ دورهٔ بعد بالا رفت" : "سیگنال سبز نبود");
    r += "\nکل دوره‌ها: " + (100*up/Math.max(total,1)) + "٪ بالا رفت";
    r += "\nآخرین معامله (میلادی): " + (int) bars.get(m-1)[0];
    r += "\nاین نتیجه تضمین سود نیست.\n\nنمودار " + (weekly ? "هفتگی" : "روزانه") + " (آبی: قیمت، نارنجی: میانگین ۲۰)";
    out.setText(r);
    chart.show(p, lo, hi);
  }

  static String num(double x) { return String.format(Locale.US, "%,d", Math.round(x)); }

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

  static class Chart extends View {
    List<Double> p; double lo, hi; Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
    Chart(Context c) { super(c); }
    void show(List<Double> data, double low, double high) { p = data; lo = low; hi = high; invalidate(); }
    protected void onDraw(Canvas c) {
      if (p == null) return;
      int m = p.size(), n = Math.min(60, m - 20), from = m - n;
      double min = lo, max = hi;
      for (int i = from; i < m; i++) { min = Math.min(min, p.get(i)); max = Math.max(max, p.get(i)); }
      float w = getWidth(), h = getHeight() - 20, dx = w / (n - 1);
      double sc = h / Math.max(max - min, 1);
      q.setStrokeWidth(4);
      q.setColor(Color.RED); float y = (float)(10 + (max - hi) * sc); c.drawLine(0, y, w, y, q);
      q.setColor(Color.rgb(0,140,0)); y = (float)(10 + (max - lo) * sc); c.drawLine(0, y, w, y, q);
      for (int i = from + 1; i < m; i++) {
        float x1 = (i - 1 - from) * dx, x2 = (i - from) * dx;
        q.setColor(Color.BLUE);
        c.drawLine(x1, (float)(10 + (max - p.get(i-1)) * sc), x2, (float)(10 + (max - p.get(i)) * sc), q);
        q.setColor(Color.rgb(255,140,0));
        c.drawLine(x1, (float)(10 + (max - avg(p, i-1, 20)) * sc), x2, (float)(10 + (max - avg(p, i, 20)) * sc), q);
      }
    }
  }
}
