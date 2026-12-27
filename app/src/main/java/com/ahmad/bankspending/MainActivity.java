package com.ahmad.bankspending;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * إدارة الراتب والمصاريف: راتب ومتبقي ومصاريف شهر وديون،
 * وقراءة رسائل الراجحي وSTC Bank فقط داخل الجوال. بلا صلاحية إنترنت.
 */
public class MainActivity extends Activity {

    private static final int REQ_SMS = 7;
    private static final int BG = Color.rgb(248, 249, 252);
    private static final int PURPLE = Color.rgb(79, 70, 229);
    private static final int INK = Color.rgb(31, 41, 55);
    private static final int MUTED = Color.rgb(107, 114, 128);
    private static final int CARD = Color.WHITE;
    private static final int LINE = Color.rgb(229, 231, 235);
    private static final int GREEN = Color.rgb(16, 160, 110);
    private static final int RED = Color.rgb(220, 55, 55);
    private static final int LIGHT = Color.rgb(226, 232, 240);

    private static final String[] MONTHS = {"يناير", "فبراير", "مارس", "أبريل", "مايو",
            "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"};
    private static final String[] CATEGORIES = {"طعام", "تسوق", "سيارة", "فواتير",
            "تحويل", "صحة", "أخرى"};
    private static final String[] TABS = {"المصاريف", "الرسائل", "الديون", "الصرف", "النسخ"};

    private SharedPreferences prefs;
    private LinearLayout headerBox;
    private TextView monthLabelView;
    private LinearLayout contentBox;
    private final List<Button> tabButtons = new ArrayList<>();

    private int selYear;
    private int selMonth; // 0-11
    private String activeTab = "الصرف";
    private boolean opsToday = true; // في تبويب الصرف: اليوم أم الشهر

    private static final class Tx {
        String id;
        long date;
        double amount;
        int type;
        String bank;
        String merchant;
        String category;
        String body;
    }

    private static final class Manual {
        String id;
        String name;
        double amount;
        String category;
        long date;
    }

    private static final class Debt {
        String id;
        String name;
        double total;
        double paid;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("bank_spending", MODE_PRIVATE);
        Calendar now = Calendar.getInstance();
        selYear = now.get(Calendar.YEAR);
        selMonth = now.get(Calendar.MONTH);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(dp(14), dp(14), dp(14), dp(24));
        scroll.addView(root);

        TextView title = text("إدارة الراتب والمصاريف", 24, PURPLE, true);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        // تنقل الشهور
        LinearLayout monthRow = row();
        Button prev = smallButton("‹");
        Button next = smallButton("›");
        monthLabelView = text("", 18, INK, true);
        final TextView monthLabel = monthLabelView;
        monthLabel.setGravity(Gravity.CENTER);
        monthLabel.setTag("monthLabel");
        prev.setOnClickListener(v -> {
            selMonth--;
            if (selMonth < 0) { selMonth = 11; selYear--; }
            refresh();
        });
        next.setOnClickListener(v -> {
            selMonth++;
            if (selMonth > 11) { selMonth = 0; selYear++; }
            refresh();
        });
        monthRow.addView(prev, new LinearLayout.LayoutParams(dp(56), dp(48)));
        monthRow.addView(monthLabel, weightParams());
        monthRow.addView(next, new LinearLayout.LayoutParams(dp(56), dp(48)));
        root.addView(monthRow);

        headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(headerBox);

        // التبويبات
        LinearLayout tabs = row();
        tabs.setBackground(rounded(LIGHT, 14, LINE));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (String tab : TABS) {
            Button b = new Button(this);
            b.setText(tab);
            b.setTextSize(14);
            b.setAllCaps(false);
            b.setOnClickListener(v -> {
                activeTab = tab;
                refresh();
            });
            tabButtons.add(b);
            tabs.addView(b, weightParams());
        }
        root.addView(tabs, topMargin(10));

        contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(contentBox);

        setContentView(scroll);
        refresh();

        if (checkSelfPermission(Manifest.permission.READ_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_SMS}, REQ_SMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_SMS) {
            refresh();
        }
    }

    // ---------- البيانات ----------

    private String monthKey() {
        return selYear + "-" + (selMonth + 1);
    }

    private long monthStart(int year, int month) {
        Calendar c = Calendar.getInstance();
        c.set(year, month, 1, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private long monthEnd(int year, int month) {
        Calendar c = Calendar.getInstance();
        c.set(year, month, 1, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.MONTH, 1);
        return c.getTimeInMillis();
    }

    private long todayStart() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private double salary() {
        return prefs.getFloat("salary_" + monthKey(), 0f);
    }

    private Set<String> deletedIds() {
        return new HashSet<>(prefs.getStringSet("deleted_tx", new HashSet<>()));
    }

    /** كل عمليات رسائل البنك غير المحذوفة، الأحدث أولًا. */
    private List<Tx> readBankSms() {
        List<Tx> result = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.READ_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            return result;
        }
        Set<String> deleted = deletedIds();
        Set<String> seen = new HashSet<>();
        Uri inbox = Uri.parse("content://sms/inbox");
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(inbox,
                    new String[]{"address", "body", "date"}, null, null, "date DESC");
            if (cursor == null) {
                return result;
            }
            int addressAt = cursor.getColumnIndex("address");
            int bodyAt = cursor.getColumnIndex("body");
            int dateAt = cursor.getColumnIndex("date");
            while (cursor.moveToNext()) {
                String sender = cursor.getString(addressAt);
                String body = cursor.getString(bodyAt);
                long date = cursor.getLong(dateAt);
                SmsParser.Result parsed = SmsParser.parse(sender, body);
                if (parsed.type == SmsParser.IGNORE) {
                    continue;
                }
                String id = txId(sender, date, body);
                if (deleted.contains(id) || !seen.add(id)) {
                    continue;
                }
                Tx tx = new Tx();
                tx.id = id;
                tx.date = date;
                tx.amount = parsed.amount;
                tx.type = parsed.type;
                tx.bank = parsed.bank;
                tx.merchant = parsed.merchant;
                tx.category = parsed.category;
                tx.body = body == null ? "" : body;
                result.add(tx);
            }
        } catch (SecurityException ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return result;
    }

    private static String txId(String sender, long date, String body) {
        return (sender == null ? "" : sender) + "|" + date + "|"
                + (body == null ? 0 : body.hashCode());
    }

    private List<Manual> manualExpenses() {
        List<Manual> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("manual", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Manual m = new Manual();
                m.id = o.optString("id");
                m.name = o.optString("name");
                m.amount = o.optDouble("amount");
                m.category = o.optString("category", "أخرى");
                m.date = o.optLong("date");
                out.add(m);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    private void saveManual(List<Manual> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Manual m : list) {
                JSONObject o = new JSONObject();
                o.put("id", m.id);
                o.put("name", m.name);
                o.put("amount", m.amount);
                o.put("category", m.category);
                o.put("date", m.date);
                arr.put(o);
            }
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("manual", arr.toString()).apply();
    }

    private List<Debt> debts() {
        List<Debt> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("debts", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Debt d = new Debt();
                d.id = o.optString("id");
                d.name = o.optString("name");
                d.total = o.optDouble("total");
                d.paid = o.optDouble("paid");
                out.add(d);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    private void saveDebts(List<Debt> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Debt d : list) {
                JSONObject o = new JSONObject();
                o.put("id", d.id);
                o.put("name", d.name);
                o.put("total", d.total);
                o.put("paid", d.paid);
                arr.put(o);
            }
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("debts", arr.toString()).apply();
    }

    private static boolean inRange(long date, long from, long to) {
        return date >= from && date < to;
    }

    private static double sumTx(List<Tx> txs, int type, long from, long to) {
        double sum = 0;
        for (Tx tx : txs) {
            if (tx.type == type && inRange(tx.date, from, to)) {
                sum += tx.amount;
            }
        }
        return sum;
    }

    private static int countTx(List<Tx> txs, int type, long from, long to) {
        int n = 0;
        for (Tx tx : txs) {
            if (tx.type == type && inRange(tx.date, from, to)) {
                n++;
            }
        }
        return n;
    }

    // ---------- العرض ----------

    private void refresh() {
        if (monthLabelView != null) {
            monthLabelView.setText(MONTHS[selMonth] + " " + selYear);
        }

        List<Tx> txs = readBankSms();
        long mFrom = monthStart(selYear, selMonth);
        long mTo = monthEnd(selYear, selMonth);
        double smsDebitMonth = sumTx(txs, SmsParser.DEBIT, mFrom, mTo);
        double manualMonth = 0;
        for (Manual m : manualExpenses()) {
            if (inRange(m.date, mFrom, mTo)) {
                manualMonth += m.amount;
            }
        }
        double debtsRemaining = 0;
        double debtsPaid = 0;
        for (Debt d : debts()) {
            debtsRemaining += Math.max(0, d.total - d.paid);
            debtsPaid += d.paid;
        }
        boolean countDebt = prefs.getBoolean("count_debt_payments", true);
        double monthTotal = smsDebitMonth + manualMonth + (countDebt ? debtsPaid : 0);
        double remaining = salary() - monthTotal;

        headerBox.removeAllViews();
        // بطاقة الراتب والمتبقي
        LinearLayout salaryCard = card();
        LinearLayout salaryRow = row();
        LinearLayout right = column();
        right.addView(text("راتب هذا الشهر (ر.س)", 15, INK, true));
        LinearLayout inputRow = row();
        final EditText salaryInput = input(salary() > 0 ? trimNum(salary()) : "",
                "مثال: 5000", true);
        Button saveSalary = smallButton("حفظ");
        saveSalary.setOnClickListener(v -> {
            double value = parseNum(salaryInput.getText().toString());
            prefs.edit().putFloat("salary_" + monthKey(), (float) value).apply();
            toast("حُفظ راتب " + MONTHS[selMonth]);
            refresh();
        });
        inputRow.addView(salaryInput, weightParams());
        inputRow.addView(saveSalary);
        right.addView(inputRow);
        LinearLayout left = column();
        left.addView(text("المتبقي", 14, MUTED, false));
        left.addView(text(money(remaining) + " ر.س", 19,
                remaining >= 0 ? GREEN : RED, true));
        salaryRow.addView(right, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f));
        salaryRow.addView(left, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        salaryCard.addView(salaryRow);
        headerBox.addView(salaryCard, topMargin(10));

        // بطاقة إجمالي مصاريف الشهر
        LinearLayout totalCard = new LinearLayout(this);
        totalCard.setOrientation(LinearLayout.VERTICAL);
        totalCard.setBackground(rounded(PURPLE, 16, PURPLE));
        totalCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView totalLabel = text("إجمالي مصاريف الشهر", 15, Color.WHITE, false);
        totalLabel.setGravity(Gravity.CENTER);
        TextView totalValue = text(money(monthTotal) + " ر.س", 26, Color.WHITE, true);
        totalValue.setGravity(Gravity.CENTER);
        totalCard.addView(totalLabel);
        totalCard.addView(totalValue);
        headerBox.addView(totalCard, topMargin(10));

        // خصومات الرسائل + ديون متبقية
        LinearLayout two = row();
        two.addView(statCard("خصومات الرسائل", money(smsDebitMonth), INK), weightParams());
        LinearLayout spacer = new LinearLayout(this);
        two.addView(spacer, new LinearLayout.LayoutParams(dp(10), 1));
        two.addView(statCard("ديون متبقية", money(debtsRemaining), INK), weightParams());
        headerBox.addView(two, topMargin(10));

        for (Button b : tabButtons) {
            boolean active = b.getText().toString().equals(activeTab);
            b.setBackground(rounded(active ? CARD : LIGHT, 12, active ? CARD : LIGHT));
            b.setTextColor(active ? PURPLE : MUTED);
            b.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        }

        contentBox.removeAllViews();
        switch (activeTab) {
            case "المصاريف":
                showExpenses(txs, mFrom, mTo);
                break;
            case "الرسائل":
                showMessages(txs, mFrom, mTo);
                break;
            case "الديون":
                showDebts();
                break;
            case "النسخ":
                showBackup(txs, monthTotal, smsDebitMonth, debtsRemaining, remaining);
                break;
            default:
                showSpending(txs, mFrom, mTo);
                break;
        }
    }

    private void showExpenses(List<Tx> txs, long mFrom, long mTo) {
        LinearLayout form = card();
        form.addView(text("اسم المصروف", 14, INK, true));
        final EditText name = input("", "مثال: مقاضي، بنزين...", false);
        form.addView(name);
        LinearLayout row2 = row();
        LinearLayout amountCol = column();
        amountCol.addView(text("المبلغ", 14, INK, true));
        final EditText amount = input("", "0.00", true);
        amountCol.addView(amount);
        LinearLayout catCol = column();
        catCol.addView(text("التصنيف", 14, INK, true));
        final Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, CATEGORIES));
        catCol.addView(spinner);
        row2.addView(amountCol, weightParams());
        row2.addView(catCol, weightParams());
        form.addView(row2);
        Button add = primaryButton("إضافة مصروف");
        add.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            double a = parseNum(amount.getText().toString());
            if (n.isEmpty() || a <= 0) {
                toast("اكتب اسم المصروف والمبلغ");
                return;
            }
            List<Manual> list = manualExpenses();
            Manual m = new Manual();
            m.id = "m" + System.currentTimeMillis();
            m.name = n;
            m.amount = a;
            m.category = CATEGORIES[spinner.getSelectedItemPosition()];
            Calendar now = Calendar.getInstance();
            m.date = (now.get(Calendar.YEAR) == selYear
                    && now.get(Calendar.MONTH) == selMonth)
                    ? System.currentTimeMillis() : mFrom + 12L * 3600 * 1000;
            list.add(0, m);
            saveManual(list);
            toast("أُضيف المصروف");
            refresh();
        });
        form.addView(add, topMargin(10));
        contentBox.addView(form, topMargin(12));

        // حسب التصنيف (يدوي + رسائل الشهر)
        Map<String, Double> byCat = new TreeMap<>();
        for (Manual m : manualExpenses()) {
            if (inRange(m.date, mFrom, mTo)) {
                byCat.merge(m.category, m.amount, Double::sum);
            }
        }
        for (Tx tx : txs) {
            if (tx.type == SmsParser.DEBIT && inRange(tx.date, mFrom, mTo)) {
                byCat.merge(tx.category, tx.amount, Double::sum);
            }
        }
        if (!byCat.isEmpty()) {
            contentBox.addView(sectionTitle("حسب التصنيف"));
            double max = 0;
            for (double v : byCat.values()) {
                max = Math.max(max, v);
            }
            for (Map.Entry<String, Double> e : byCat.entrySet()) {
                LinearLayout line = row();
                line.addView(text(e.getKey(), 15, INK, false),
                        new LinearLayout.LayoutParams(dp(90),
                                LinearLayout.LayoutParams.WRAP_CONTENT));
                LinearLayout barWrap = new LinearLayout(this);
                barWrap.setBackground(rounded(LIGHT, 6, LIGHT));
                View bar = new View(this);
                bar.setBackground(rounded(PURPLE, 6, PURPLE));
                int w = max > 0 ? (int) (dp(170) * e.getValue() / max) : dp(4);
                barWrap.addView(bar, new LinearLayout.LayoutParams(
                        Math.max(dp(4), w), dp(12)));
                line.addView(barWrap, weightParams());
                TextView val = text(money(e.getValue()), 15, INK, true);
                val.setGravity(Gravity.END);
                line.addView(val, new LinearLayout.LayoutParams(dp(95),
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                contentBox.addView(line, topMargin(6));
            }
        }

        contentBox.addView(sectionTitle("مصاريف يدوية هذا الشهر"));
        boolean any = false;
        for (Manual m : manualExpenses()) {
            if (!inRange(m.date, mFrom, mTo)) {
                continue;
            }
            any = true;
            LinearLayout item = card();
            LinearLayout r = row();
            LinearLayout info = column();
            info.addView(text(m.name, 16, INK, true));
            info.addView(text(m.category + " - " + fmtDate(m.date), 13, MUTED, false));
            r.addView(info, weightParams());
            r.addView(text(money(m.amount), 16, RED, true));
            Button del = deleteButton();
            final Manual target = m;
            del.setOnClickListener(v -> confirmDelete("حذف المصروف «" + target.name + "»؟",
                    () -> {
                        List<Manual> list = manualExpenses();
                        list.removeIf(x -> x.id.equals(target.id));
                        saveManual(list);
                        refresh();
                    }));
            r.addView(del);
            item.addView(r);
            contentBox.addView(item, topMargin(8));
        }
        if (!any) {
            contentBox.addView(emptyText("لا مصاريف يدوية في هذا الشهر بعد."));
        }
    }

    private void showMessages(List<Tx> txs, long mFrom, long mTo) {
        if (checkSelfPermission(Manifest.permission.READ_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            LinearLayout card = card();
            card.addView(text("يحتاج التطبيق إذن قراءة الرسائل عشان يقرأ رسائل الراجحي وSTC Bank تلقائيًا.",
                    16, INK, true));
            card.addView(text("اضغط «سماح» إذا ظهر طلب الإذن.\n"
                    + "إذا ما ظهر أو رُفض: الإعدادات ← التطبيقات ← إدارة الراتب والمصاريف ← الأذونات ← الرسائل النصية ← سماح.\n"
                    + "وإذا طلع «إعدادات مقيدة»: الإعدادات ← التطبيقات ← إدارة الراتب والمصاريف ← النقاط الثلاث فوق ← السماح بالإعدادات المقيدة، ثم فعّل إذن الرسائل.",
                    14, MUTED, false));
            Button ask = primaryButton("السماح بقراءة الرسائل");
            ask.setOnClickListener(v -> requestPermissions(
                    new String[]{Manifest.permission.READ_SMS}, REQ_SMS));
            card.addView(ask, topMargin(10));
            contentBox.addView(card, topMargin(12));
            return;
        }
        contentBox.addView(sectionTitle("عمليات رسائل البنك هذا الشهر"));
        contentBox.addView(text("الخصم والتحويل المكتمل يُحسب صرف، والإيداع وارد. "
                + "رمز التحقق ورسالة تأكيد العملية قبل التنفيذ والرصيد فقط لا تُحسب.",
                13, MUTED, false));
        boolean any = false;
        for (Tx tx : txs) {
            if (!inRange(tx.date, mFrom, mTo)) {
                continue;
            }
            any = true;
            contentBox.addView(txRow(tx), topMargin(8));
        }
        if (!any) {
            contentBox.addView(emptyText("ما لقيت عمليات من الراجحي أو STC Bank في هذا الشهر. "
                    + "تأكد إن رسائل البنك توصلك برسائل نصية على هذا الجوال."));
        }
    }

    private void showDebts() {
        LinearLayout form = card();
        form.addView(text("اسم الدائن", 14, INK, true));
        final EditText name = input("", "اسم الشخص أو الجهة", false);
        form.addView(name);
        LinearLayout row2 = row();
        LinearLayout totalCol = column();
        totalCol.addView(text("إجمالي الدين", 14, INK, true));
        final EditText total = input("", "0.00", true);
        totalCol.addView(total);
        LinearLayout paidCol = column();
        paidCol.addView(text("المدفوع سابقًا", 14, INK, true));
        final EditText paid = input("", "0.00", true);
        paidCol.addView(paid);
        row2.addView(totalCol, weightParams());
        row2.addView(paidCol, weightParams());
        form.addView(row2);
        Button add = primaryButton("إضافة دين");
        add.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            double t = parseNum(total.getText().toString());
            double p = parseNum(paid.getText().toString());
            if (n.isEmpty() || t <= 0) {
                toast("اكتب اسم الدائن وإجمالي الدين");
                return;
            }
            List<Debt> list = debts();
            Debt d = new Debt();
            d.id = "d" + System.currentTimeMillis();
            d.name = n;
            d.total = t;
            d.paid = Math.min(p, t);
            list.add(0, d);
            saveDebts(list);
            toast("أُضيف الدين");
            refresh();
        });
        form.addView(add, topMargin(10));
        final CheckBox countDebt = new CheckBox(this);
        countDebt.setText("احتساب الدفعات من راتب الشهر");
        countDebt.setTextSize(15);
        countDebt.setChecked(prefs.getBoolean("count_debt_payments", true));
        countDebt.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean("count_debt_payments", checked).apply();
            refresh();
        });
        form.addView(countDebt, topMargin(8));
        contentBox.addView(form, topMargin(12));

        contentBox.addView(sectionTitle("ديوني"));
        boolean any = false;
        for (Debt d : debts()) {
            any = true;
            double remaining = Math.max(0, d.total - d.paid);
            LinearLayout item = card();
            LinearLayout r = row();
            LinearLayout info = column();
            info.addView(text(d.name, 16, INK, true));
            info.addView(text("الإجمالي " + money(d.total) + " - المدفوع "
                    + money(d.paid) + " - المتبقي " + money(remaining), 13, MUTED, false));
            r.addView(info, weightParams());
            r.addView(text(money(remaining), 16, RED, true));
            Button del = deleteButton();
            final Debt target = d;
            del.setOnClickListener(v -> confirmDelete("حذف دين «" + target.name + "»؟",
                    () -> {
                        List<Debt> list = debts();
                        list.removeIf(x -> x.id.equals(target.id));
                        saveDebts(list);
                        refresh();
                    }));
            r.addView(del);
            item.addView(r);
            contentBox.addView(item, topMargin(8));
        }
        if (!any) {
            contentBox.addView(emptyText("لا ديون مسجلة."));
        }
    }

    private void showSpending(List<Tx> txs, long mFrom, long mTo) {
        long tFrom = todayStart();
        long tTo = tFrom + 24L * 3600 * 1000;
        double totalDebit = sumTx(txs, SmsParser.DEBIT, 0, Long.MAX_VALUE);
        double totalCredit = sumTx(txs, SmsParser.CREDIT, 0, Long.MAX_VALUE);
        double todayDebit = sumTx(txs, SmsParser.DEBIT, tFrom, tTo);
        int todayCount = countTx(txs, SmsParser.DEBIT, tFrom, tTo);
        double monthDebit = sumTx(txs, SmsParser.DEBIT, mFrom, mTo);
        int monthCount = countTx(txs, SmsParser.DEBIT, mFrom, mTo);

        LinearLayout two1 = row();
        two1.addView(statCard("مجموع الصرف", money(totalDebit) + " ر.س", RED), weightParams());
        two1.addView(spacer(), new LinearLayout.LayoutParams(dp(10), 1));
        two1.addView(statCard("مجموع الوارد", money(totalCredit) + " ر.س", GREEN), weightParams());
        contentBox.addView(two1, topMargin(12));

        LinearLayout two2 = row();
        two2.addView(statCard("صرفت اليوم (" + todayCount + " عملية)",
                money(todayDebit) + " ر.س", RED), weightParams());
        two2.addView(spacer(), new LinearLayout.LayoutParams(dp(10), 1));
        two2.addView(statCard("صرفت هذا الشهر (" + monthCount + " عملية)",
                money(monthDebit) + " ر.س", RED), weightParams());
        contentBox.addView(two2, topMargin(10));

        // مفتاح اليوم / الشهر لقائمة العمليات
        LinearLayout toggle = row();
        toggle.setBackground(rounded(LIGHT, 14, LIGHT));
        toggle.setPadding(dp(4), dp(4), dp(4), dp(4));
        Button todayBtn = toggleButton("عمليات اليوم", opsToday);
        Button monthBtn = toggleButton("عمليات الشهر", !opsToday);
        todayBtn.setOnClickListener(v -> { opsToday = true; refresh(); });
        monthBtn.setOnClickListener(v -> { opsToday = false; refresh(); });
        toggle.addView(todayBtn, weightParams());
        toggle.addView(monthBtn, weightParams());
        contentBox.addView(toggle, topMargin(14));

        long from = opsToday ? tFrom : mFrom;
        long to = opsToday ? tTo : mTo;
        contentBox.addView(sectionTitle(opsToday
                ? "عمليات صرف اليوم كاملة (" + todayCount + " عملية)"
                : "عمليات صرف الشهر كاملة (" + monthCount + " عملية)"));
        boolean any = false;
        for (Tx tx : txs) {
            if (tx.type != SmsParser.DEBIT || !inRange(tx.date, from, to)) {
                continue;
            }
            any = true;
            contentBox.addView(txRow(tx), topMargin(8));
        }
        if (!any) {
            contentBox.addView(emptyText(opsToday
                    ? "لا عمليات صرف اليوم بعد." : "لا عمليات صرف في هذا الشهر."));
        }

        // المصروف اليومي لهذا الشهر
        contentBox.addView(sectionTitle("المصروف اليومي لهذا الشهر"));
        Map<Long, double[]> byDay = new LinkedHashMap<>();
        for (Tx tx : txs) {
            if (tx.type != SmsParser.DEBIT || !inRange(tx.date, mFrom, mTo)) {
                continue;
            }
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(tx.date);
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            double[] agg = byDay.computeIfAbsent(c.getTimeInMillis(), k -> new double[2]);
            agg[0] += tx.amount;
            agg[1] += 1;
        }
        List<Map.Entry<Long, double[]>> days = new ArrayList<>(byDay.entrySet());
        days.sort((a, b) -> Long.compare(b.getKey(), a.getKey()));
        if (days.isEmpty()) {
            contentBox.addView(emptyText("لا مصروف يومي في هذا الشهر."));
        }
        for (Map.Entry<Long, double[]> e : days) {
            LinearLayout item = card();
            LinearLayout r = row();
            LinearLayout info = column();
            info.addView(text(fmtDay(e.getKey()), 15, INK, true));
            info.addView(text((int) e.getValue()[1] + " عملية", 13, MUTED, false));
            r.addView(info, weightParams());
            r.addView(text(money(e.getValue()[0]), 16, RED, true));
            item.addView(r);
            contentBox.addView(item, topMargin(8));
        }
    }

    private void showBackup(List<Tx> txs, double monthTotal, double smsDebitMonth,
                            double debtsRemaining, double remaining) {
        long mFrom = monthStart(selYear, selMonth);
        long mTo = monthEnd(selYear, selMonth);
        String summary = "إدارة الراتب والمصاريف - " + MONTHS[selMonth] + " " + selYear + "\n"
                + "الراتب: " + money(salary()) + " ر.س\n"
                + "إجمالي مصاريف الشهر: " + money(monthTotal) + " ر.س\n"
                + "خصومات الرسائل: " + money(smsDebitMonth) + " ر.س\n"
                + "ديون متبقية: " + money(debtsRemaining) + " ر.س\n"
                + "المتبقي: " + money(remaining) + " ر.س\n"
                + "مجموع الصرف: " + money(sumTx(txs, SmsParser.DEBIT, 0, Long.MAX_VALUE)) + " ر.س\n"
                + "مجموع الوارد: " + money(sumTx(txs, SmsParser.CREDIT, 0, Long.MAX_VALUE)) + " ر.س";

        LinearLayout card = card();
        card.addView(text("النسخ الاحتياطي داخل جوالك", 16, INK, true));
        card.addView(text(summary, 14, MUTED, false));
        Button copySummary = primaryButton("نسخ ملخص الشهر");
        copySummary.setOnClickListener(v -> {
            copyToClipboard("ملخص الشهر", summary);
            toast("نُسخ الملخص");
        });
        card.addView(copySummary, topMargin(10));

        Button copyOps = primaryButton("نسخ عمليات الشهر");
        copyOps.setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            for (Tx tx : txs) {
                if (!inRange(tx.date, mFrom, mTo)) {
                    continue;
                }
                sb.append(tx.type == SmsParser.DEBIT ? "صرف " : "وارد ")
                        .append(money(tx.amount)).append(" ر.س - ")
                        .append(tx.merchant).append(" - ").append(tx.category)
                        .append(" - ").append(tx.bank).append(" - ")
                        .append(fmtDateTime(tx.date)).append("\n");
            }
            copyToClipboard("عمليات الشهر",
                    sb.length() == 0 ? "لا عمليات في هذا الشهر" : sb.toString());
            toast("نُسخت العمليات");
        });
        card.addView(copyOps, topMargin(8));

        Button exportBtn = primaryButton("تصدير نسخة احتياطية JSON للحافظة");
        exportBtn.setOnClickListener(v -> {
            copyToClipboard("نسخة احتياطية", exportJson());
            toast("نُسخت النسخة الاحتياطية، الصقها في ملف أو ملاحظة عندك");
        });
        card.addView(exportBtn, topMargin(8));

        Button importBtn = primaryButton("استيراد نسخة JSON من الحافظة");
        importBtn.setOnClickListener(v -> {
            String clip = readClipboard();
            if (clip == null || !importJson(clip)) {
                toast("ما لقيت نسخة صالحة في الحافظة");
                return;
            }
            toast("استُوردت النسخة الاحتياطية");
            refresh();
        });
        card.addView(importBtn, topMargin(8));
        contentBox.addView(card, topMargin(12));
    }

    private String exportJson() {
        try {
            JSONObject root = new JSONObject();
            JSONObject salaries = new JSONObject();
            for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
                if (e.getKey().startsWith("salary_") && e.getValue() instanceof Float) {
                    salaries.put(e.getKey(), ((Float) e.getValue()).doubleValue());
                }
            }
            root.put("salaries", salaries);
            root.put("manual", new JSONArray(prefs.getString("manual", "[]")));
            root.put("debts", new JSONArray(prefs.getString("debts", "[]")));
            root.put("deleted_tx", new JSONArray(deletedIds()));
            root.put("count_debt_payments",
                    prefs.getBoolean("count_debt_payments", true));
            return root.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    private boolean importJson(String clip) {
        try {
            JSONObject root = new JSONObject(clip.trim());
            SharedPreferences.Editor editor = prefs.edit();
            JSONObject salaries = root.optJSONObject("salaries");
            if (salaries != null) {
                JSONArray keys = salaries.names();
                if (keys != null) {
                    for (int i = 0; i < keys.length(); i++) {
                        String key = keys.getString(i);
                        editor.putFloat(key, (float) salaries.optDouble(key));
                    }
                }
            }
            if (root.has("manual")) {
                editor.putString("manual", root.getJSONArray("manual").toString());
            }
            if (root.has("debts")) {
                editor.putString("debts", root.getJSONArray("debts").toString());
            }
            if (root.has("deleted_tx")) {
                JSONArray arr = root.getJSONArray("deleted_tx");
                Set<String> set = new HashSet<>();
                for (int i = 0; i < arr.length(); i++) {
                    set.add(arr.optString(i));
                }
                editor.putStringSet("deleted_tx", set);
            }
            if (root.has("count_debt_payments")) {
                editor.putBoolean("count_debt_payments",
                        root.optBoolean("count_debt_payments", true));
            }
            editor.apply();
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    // ---------- صف عملية وتفاصيلها ----------

    private View txRow(final Tx tx) {
        LinearLayout item = card();
        LinearLayout r = row();
        LinearLayout info = column();
        info.addView(text(tx.merchant, 16, INK, true));
        info.addView(text(tx.category + " - " + tx.bank, 13, MUTED, false));
        info.addView(text(fmtDateTime(tx.date), 13, MUTED, false));
        r.addView(info, weightParams());
        LinearLayout amountCol = column();
        TextView amount = text(money(tx.amount), 17,
                tx.type == SmsParser.DEBIT ? RED : GREEN, true);
        amount.setGravity(Gravity.END);
        amountCol.addView(amount);
        TextView cur = text("ر.س", 12, MUTED, false);
        cur.setGravity(Gravity.END);
        amountCol.addView(cur);
        Button del = deleteButton();
        del.setOnClickListener(v -> confirmDelete(
                "حذف عملية «" + tx.merchant + "» بمبلغ " + money(tx.amount) + " ر.س؟\n"
                        + "بينقص من المجاميع وما ترجع من نفس الرسالة.",
                () -> {
                    Set<String> deleted = deletedIds();
                    deleted.add(tx.id);
                    prefs.edit().putStringSet("deleted_tx", deleted).apply();
                    refresh();
                }));
        amountCol.addView(del);
        r.addView(amountCol);
        item.addView(r);
        item.setOnClickListener(v -> showTxDetail(tx));
        return item;
    }

    private void showTxDetail(Tx tx) {
        String message = "المتجر أو الجهة: " + tx.merchant + "\n"
                + "المبلغ: " + money(tx.amount) + " ر.س\n"
                + "التصنيف: " + tx.category + "\n"
                + "البنك: " + tx.bank + "\n"
                + "التاريخ والوقت: " + fmtDateTime(tx.date) + "\n"
                + "نوع العملية: " + (tx.type == SmsParser.DEBIT ? "خصم - صرف" : "إيداع - وارد")
                + "\n\nرسالة البنك الأصلية:\n" + tx.body;
        new AlertDialog.Builder(this)
                .setTitle("تفاصيل العملية")
                .setMessage(message)
                .setPositiveButton("إغلاق", null)
                .show();
    }

    private void confirmDelete(String message, final Runnable action) {
        new AlertDialog.Builder(this)
                .setTitle("تأكيد الحذف")
                .setMessage(message)
                .setPositiveButton("حذف", (dialog, which) -> action.run())
                .setNegativeButton("إلغاء", null)
                .show();
    }

    // ---------- أدوات واجهة ----------

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 16, LINE));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        return c;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout column() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private LinearLayout spacer() {
        return new LinearLayout(this);
    }

    private LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams topMargin(int marginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(marginDp);
        return p;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    private TextView sectionTitle(String value) {
        TextView t = text(value, 17, INK, true);
        t.setPadding(0, dp(16), 0, dp(4));
        return t;
    }

    private TextView emptyText(String value) {
        TextView t = text(value, 14, MUTED, false);
        t.setPadding(0, dp(8), 0, dp(8));
        return t;
    }

    private LinearLayout statCard(String label, String value, int valueColor) {
        LinearLayout c = card();
        TextView l = text(label, 14, MUTED, false);
        l.setGravity(Gravity.CENTER);
        TextView v = text(value, 19, valueColor, true);
        v.setGravity(Gravity.CENTER);
        c.addView(l);
        c.addView(v);
        return c;
    }

    private EditText input(String value, String hint, boolean numeric) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setBackground(rounded(CARD, 12, LINE));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (numeric) {
            e.setInputType(InputType.TYPE_CLASS_NUMBER
                    | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        }
        return e;
    }

    private Button smallButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setTextColor(PURPLE);
        b.setBackground(rounded(LIGHT, 12, LIGHT));
        return b;
    }

    private Button primaryButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(PURPLE, 14, PURPLE));
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        return b;
    }

    private Button toggleButton(String label, boolean active) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setBackground(rounded(active ? CARD : LIGHT, 12, active ? CARD : LIGHT));
        b.setTextColor(active ? PURPLE : MUTED);
        b.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        return b;
    }

    private Button deleteButton() {
        Button b = new Button(this);
        b.setText("حذف");
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(RED);
        b.setBackground(rounded(Color.rgb(254, 226, 226), 10,
                Color.rgb(254, 226, 226)));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        return b;
    }

    private void copyToClipboard(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
        }
    }

    private String readClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()
                || cm.getPrimaryClip().getItemCount() == 0) {
            return null;
        }
        CharSequence text = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        return text == null ? null : text.toString();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private static String money(double value) {
        return String.format(Locale.ROOT, "%,.2f", value);
    }

    private static String trimNum(double value) {
        if (value == Math.floor(value)) {
            return String.format(Locale.ROOT, "%.0f", value);
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static double parseNum(String value) {
        if (value == null) {
            return 0;
        }
        String cleaned = SmsParser.normalizeDigits(value)
                .replace(",", "").replace("ر.س", "").trim();
        try {
            return Double.parseDouble(cleaned);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String fmtDate(long millis) {
        return new SimpleDateFormat("d MMMM yyyy", new Locale("ar"))
                .format(new Date(millis));
    }

    private String fmtDay(long millis) {
        return new SimpleDateFormat("EEEE، d MMMM", new Locale("ar"))
                .format(new Date(millis));
    }

    private String fmtDateTime(long millis) {
        return new SimpleDateFormat("d MMMM yyyy - h:mm a", new Locale("ar"))
                .format(new Date(millis));
    }
}