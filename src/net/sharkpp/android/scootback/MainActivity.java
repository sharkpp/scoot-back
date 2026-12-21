package net.sharkpp.android.scootback;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.security.MessageDigest;

public class MainActivity extends Activity {

private static final int COLOR_BAR = 0xFF0B4F5C;
private static final int COLOR_SECTION = 0xFF0B6E7E;
private static final int COLOR_SUB = 0xFF666666;
private static final int COLOR_DIVIDER = 0xFFE0E0E0;

private SharedPreferences prefs;
private TextView statusView;
private TextView distanceView;
private TextView detailView;
private Button startStopButton;
private TextView permCameraView;
private TextView permNotifView;
private TextView permOverlayView;
private TextView permUsageView;
private LinearLayout permRowsContainer;
private View permSummaryRow;
private boolean permExpanded = false;
private TextView batteryView;
private TextView targetAppsSubView;
private LinearLayout targetRowView;
private LinearLayout pickerList;
private EditText pickerSearch;
private int pickerFilter = 0;
private final List<String[]> pickerApps = new ArrayList<String[]>();
private LinearLayout debugContainer;
private FrameLayout pageHost;
private LinearLayout drawerPanel;
private View drawerScrim;
private LinearLayout drawerMenu;
private TextView barTitle;
private String currentPage = "ダッシュボード";
private long lastIconTapAt = 0;
private final java.util.Map<String, View> pages =
new java.util.LinkedHashMap<String, View>();
private TextView logView;
private EditText calibDistInput;
private String lastValidCalibDist = "30";
private boolean initializing = true;
private LinearLayout lockContainer;
private TextView lockQuestionView;
private TextView lockErrorView;
private EditText lockInput;
private int lockAnswer = 0;
private boolean unlocked = false;
private long lockGraceUntil = 0;
private Spinner lockSpinner;
private View changePasscodeRow;
private final Random random = new Random();

private final Handler handler = new Handler(Looper.getMainLooper());
private final Runnable poll = new Runnable() {
@Override public void run() {
updateLive();
handler.postDelayed(this, 500);
}
};

@Override
protected void onCreate(Bundle savedInstanceState) {
super.onCreate(savedInstanceState);
DiagLog.init(this);
DiagLog.log("MainActivity onCreate");
prefs = getSharedPreferences(GuardService.PREFS, MODE_PRIVATE);

LinearLayout root = new LinearLayout(this);
root.setOrientation(LinearLayout.VERTICAL);
root.setBackgroundColor(Color.WHITE);

// App bar with hamburger menu
LinearLayout bar = new LinearLayout(this);
bar.setOrientation(LinearLayout.HORIZONTAL);
bar.setGravity(Gravity.CENTER_VERTICAL);
bar.setBackgroundColor(COLOR_BAR);
TextView hamburger = new TextView(this);
hamburger.setText("☰");
hamburger.setTextColor(Color.WHITE);
hamburger.setTextSize(24);
hamburger.setPadding(dp(16), dp(10), dp(8), dp(10));
hamburger.setClickable(true);
hamburger.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
setDrawerOpen(drawerPanel.getVisibility() != View.VISIBLE);
}
});
bar.addView(hamburger);
barTitle = new TextView(this);
barTitle.setText("ダッシュボード");
barTitle.setTextColor(Color.WHITE);
barTitle.setTextSize(20);
barTitle.setPadding(dp(8), dp(14), dp(16), dp(14));
bar.addView(barTitle);
root.addView(bar);

pageHost = new FrameLayout(this);
root.addView(pageHost, new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
LinearLayout dashboardPage = makePage("ダッシュボード");
LinearLayout settingsPage = makePage("設定");
LinearLayout versionPage = makePage("バージョン情報");
LinearLayout licensePage = makePage("ライセンス表示");
LinearLayout debugPage = makePage("デバッグ");
LinearLayout pickerPage = makeFixedPage("対象アプリを選択");
buildPickerPage(pickerPage);
LinearLayout content = dashboardPage;
// 初期設定は設定ページの一番下のセクションとして置く（メニュー項目なし）
LinearLayout setupSection = new LinearLayout(this);
setupSection.setOrientation(LinearLayout.VERTICAL);

// ---- 状態 ----
content.addView(sectionHeader("状態"));
distanceView = new TextView(this);
distanceView.setTextSize(20);
distanceView.setPadding(dp(16), dp(8), dp(16), 0);
content.addView(distanceView);
statusView = new TextView(this);
statusView.setTextSize(16);
statusView.setTextColor(COLOR_SUB);
statusView.setPadding(dp(16), dp(2), dp(16), dp(8));
content.addView(statusView);

startStopButton = new Button(this);
startStopButton.setAllCaps(false);
startStopButton.setTextSize(17);
startStopButton.setTextColor(Color.WHITE);
startStopButton.setBackgroundColor(COLOR_SECTION);
LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
btnLp.setMargins(dp(16), dp(8), dp(16), dp(16));
startStopButton.setLayoutParams(btnLp);
startStopButton.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
if (GuardService.running) {
GuardService.setMonitoringDesired(MainActivity.this, false);
stopService(new Intent(MainActivity.this, GuardService.class));
} else {
startGuard(false);
}
}
});
content.addView(startStopButton);

// ---- ダッシュボード: 対象アプリ ----
dashboardPage.addView(sectionHeader("対象アプリ"));
LinearLayout targetSection = new LinearLayout(this);
targetSection.setOrientation(LinearLayout.VERTICAL);
dashboardPage.addView(targetSection);

// ---- 初期設定: 権限 ----
content = setupSection;
content.addView(sectionHeader("権限"));
TextView permSummaryMark = statusMark();
permSummaryMark.setText("✅");
permSummaryRow = clickableRow("権限", "すべて許可済み（タップで詳細）", permSummaryMark,
new View.OnClickListener() {
@Override public void onClick(View v) {
permExpanded = !permExpanded;
}
});
content.addView(permSummaryRow);
permRowsContainer = new LinearLayout(this);
permRowsContainer.setOrientation(LinearLayout.VERTICAL);
content.addView(permRowsContainer);
permCameraView = statusMark();
permRowsContainer.addView(clickableRow("カメラ", "顔との距離の推定に使用", permCameraView,
new View.OnClickListener() {
@Override public void onClick(View v) {
requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
}
}));
permNotifView = statusMark();
permRowsContainer.addView(clickableRow("通知", "監視中であることの表示に使用", permNotifView,
new View.OnClickListener() {
@Override public void onClick(View v) {
if (Build.VERSION.SDK_INT >= 33) {
requestPermissions(
new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
}
}
}));
permOverlayView = statusMark();
permRowsContainer.addView(clickableRow("他のアプリの上に重ねて表示", "警告バナー／黒画面の表示に使用",
permOverlayView, new View.OnClickListener() {
@Override public void onClick(View v) {
requestOverlayPermission();
}
}));
permUsageView = statusMark();
permRowsContainer.addView(clickableRow("使用状況アクセス", "対象アプリが前面かどうかの判定に使用",
permUsageView, new View.OnClickListener() {
@Override public void onClick(View v) {
requestUsageAccess();
}
}));

// ---- 監視対象 ----
content = targetSection;
Spinner scopeSpinner = spinner(new String[]{"選んだアプリだけ", "すべてのアプリ"},
prefs.getBoolean("targetOnly", true)? 0: 1,
new AdapterView.OnItemSelectedListener() {
@Override public void onItemSelected(AdapterView<?> parent, View view,
int position, long id) {
if (initializing) return;
prefs.edit().putBoolean("targetOnly", position == 0).apply();
updateTargetRowEnabled();
}
@Override public void onNothingSelected(AdapterView<?> parent) {
}
});
content.addView(controlRow("監視範囲", "選んだアプリの使用中だけカメラを動かす", scopeSpinner));

targetAppsSubView = new TextView(this);
targetAppsSubView.setTextColor(COLOR_SUB);
targetAppsSubView.setTextSize(13);
LinearLayout targetRow = new LinearLayout(this);
targetRowView = targetRow;
targetRow.setOrientation(LinearLayout.VERTICAL);
targetRow.setPadding(dp(16), dp(10), dp(16), dp(10));
TextView targetTitle = new TextView(this);
targetTitle.setText("対象アプリ");
targetTitle.setTextSize(16);
targetRow.addView(targetTitle);
targetRow.addView(targetAppsSubView);
targetRow.setClickable(true);
targetRow.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
pickTargetApps();
}
});
content.addView(targetRow);
content.addView(divider());

// ---- 設定: 警告設定 ----
content = settingsPage;
content.addView(sectionHeader("警告設定"));
final float[] distOptions = {15f, 20f, 25f, 30f, 35f, 40f};
String[] distLabels = new String[distOptions.length];
int distIndex = 2;
for (int i = 0; i < distOptions.length; i++) {
distLabels[i] = String.format(Locale.JAPAN, "%.0f cm", distOptions[i]);
if (distOptions[i] == prefs.getFloat("thresholdCm", 25f)) distIndex = i;
}
Spinner distSpinner = spinner(distLabels, distIndex,
new AdapterView.OnItemSelectedListener() {
@Override public void onItemSelected(AdapterView<?> parent, View view,
int position, long id) {
if (initializing) return;
prefs.edit().putFloat("thresholdCm", distOptions[position]).apply();
}
@Override public void onNothingSelected(AdapterView<?> parent) {
}
});
content.addView(controlRow("警告距離", "この距離より近づくと警告する", distSpinner));

Spinner modeSpinner = spinner(
new String[]{"バナーのみ", "黒画面のみ", "バナー → 黒画面"},
prefs.getInt("mode", 2),
new AdapterView.OnItemSelectedListener() {
@Override public void onItemSelected(AdapterView<?> parent, View view,
int position, long id) {
if (initializing) return;
prefs.edit().putInt("mode", position).apply();
}
@Override public void onNothingSelected(AdapterView<?> parent) {
}
});
content.addView(controlRow("警告方式", "段階表示では3秒後に黒画面になる", modeSpinner));

content.addView(switchRow("近接センサー補助", "極端に近い場合に近接センサーでも判定する",
prefs.getBoolean("proximityAssist", true),
new Switch.OnCheckedChangeListener() {
@Override public void onCheckedChanged(android.widget.CompoundButton b,
boolean checked) {
prefs.edit().putBoolean("proximityAssist", checked).apply();
}
}));
content.addView(switchRow("警告時の振動", "近すぎを検出したときに振動する",
prefs.getBoolean("vibrate", true),
new Switch.OnCheckedChangeListener() {
@Override public void onCheckedChanged(android.widget.CompoundButton b,
boolean checked) {
prefs.edit().putBoolean("vibrate", checked).apply();
}
}));

// ---- 校正 ----
content.addView(sectionHeader("校正"));
LinearLayout calibRow = new LinearLayout(this);
calibRow.setOrientation(LinearLayout.HORIZONTAL);
calibRow.setGravity(Gravity.CENTER_VERTICAL);
calibRow.setPadding(dp(16), dp(8), dp(16), dp(8));
LinearLayout calibTexts = new LinearLayout(this);
calibTexts.setOrientation(LinearLayout.VERTICAL);
TextView calibTitle = new TextView(this);
calibTitle.setText("基準距離で校正");
calibTitle.setTextSize(16);
calibTexts.addView(calibTitle);
TextView calibSub = new TextView(this);
calibSub.setText("監視中に、入力した距離で顔を向けて押す");
calibSub.setTextColor(COLOR_SUB);
calibSub.setTextSize(13);
calibTexts.addView(calibSub);
calibRow.addView(calibTexts, new LinearLayout.LayoutParams(
0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
calibDistInput = new EditText(this);
calibDistInput.setInputType(
InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
lastValidCalibDist = String.valueOf((int) prefs.getFloat("calibDistCm", 30f));
calibDistInput.setText(lastValidCalibDist);
calibDistInput.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
calibDistInput.setPadding(dp(8), dp(8), dp(32), dp(8));
calibDistInput.setSelectAllOnFocus(true);
calibDistInput.setOnFocusChangeListener(new View.OnFocusChangeListener() {
@Override public void onFocusChange(View v, boolean hasFocus) {
if (hasFocus) return;
try {
float d = Float.parseFloat(calibDistInput.getText().toString().trim());
if (d < 10 || d > 80) throw new NumberFormatException();
lastValidCalibDist = calibDistInput.getText().toString().trim();
} catch (Exception e) {
calibDistInput.setText(lastValidCalibDist);
}
}
});
FrameLayout calibField = new FrameLayout(this);
calibField.addView(calibDistInput, new FrameLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
TextView calibUnit = new TextView(this);
calibUnit.setText("cm");
calibUnit.setTextColor(COLOR_SUB);
calibUnit.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
calibUnit.setPadding(0, 0, dp(8), 0);
calibField.addView(calibUnit, new FrameLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
calibRow.addView(calibField, new LinearLayout.LayoutParams(
dp(92), ViewGroup.LayoutParams.WRAP_CONTENT));
Button calibButton = new Button(this);
calibButton.setText("校正");
calibButton.setAllCaps(false);
calibButton.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
calibrate();
}
});
calibRow.addView(calibButton);
content.addView(calibRow);
content.addView(divider());

// ---- その他 ----
content.addView(sectionHeader("その他"));
batteryView = statusMark();
setupSection.addView(clickableRow("電池の最適化から除外", "監視が止まりにくくなる（任意）",
batteryView, new View.OnClickListener() {
@Override public void onClick(View v) {
requestBatteryExemption();
}
}));
lockSpinner = spinner(new String[]{"なし", "パスコード", "九九"},
prefs.getInt("lockMode", 0),
new AdapterView.OnItemSelectedListener() {
@Override public void onItemSelected(AdapterView<?> parent, View view,
int position, long id) {
if (initializing) return;
onLockModeSelected(position);
}
@Override public void onNothingSelected(AdapterView<?> parent) {
}
});
content.addView(controlRow("設定ロック", "設定画面を開くときに解除が必要になる", lockSpinner));
changePasscodeRow = clickableRow("パスコードを変更", "4桁の数字", statusMark(),
new View.OnClickListener() {
@Override public void onClick(View v) {
promptSetPasscode(false);
}
});
content.addView(changePasscodeRow);


// ---- デバッグ ----
debugContainer = debugPage;
debugContainer.addView(switchRow("顔認識状態オーバーレイ",
"監視中、画面左上に顔の検出状態・信頼度・推定距離を表示する",
prefs.getBoolean("debugOverlay", false),
new Switch.OnCheckedChangeListener() {
@Override public void onCheckedChanged(android.widget.CompoundButton b,
boolean checked) {
prefs.edit().putBoolean("debugOverlay", checked).apply();
}
}));
detailView = new TextView(this);
detailView.setTextSize(14);
detailView.setPadding(dp(16), dp(8), dp(16), dp(8));
debugContainer.addView(detailView);
TextView sensorTitle = new TextView(this);
sensorTitle.setText("センサー一覧");
sensorTitle.setTextSize(16);
sensorTitle.setPadding(dp(16), dp(8), dp(16), 0);
debugContainer.addView(sensorTitle);
TextView sensors = new TextView(this);
sensors.setText(sensorInventory());
sensors.setTextIsSelectable(true);
sensors.setTextSize(12);
sensors.setPadding(dp(16), dp(4), dp(16), dp(8));
debugContainer.addView(sensors);
TextView logTitle = new TextView(this);
logTitle.setText("診断ログ（長押しでコピー可）");
logTitle.setTextSize(16);
logTitle.setPadding(dp(16), dp(8), dp(16), 0);
debugContainer.addView(logTitle);
logView = new TextView(this);
logView.setTextIsSelectable(true);
logView.setTextSize(12);
logView.setPadding(dp(16), dp(4), dp(16), dp(8));
debugContainer.addView(logView);
Button logRefresh = new Button(this);
logRefresh.setText("診断ログを更新");
logRefresh.setAllCaps(false);
logRefresh.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
logView.setText(DiagLog.readTail(6000));
}
});
debugContainer.addView(logRefresh);
Button logClear = new Button(this);
logClear.setText("診断ログを消す");
logClear.setAllCaps(false);
logClear.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
DiagLog.clear();
logView.setText("(ログなし)");
}
});
debugContainer.addView(logClear);

settingsPage.addView(sectionHeader("初期設定"));
settingsPage.addView(setupSection);
buildVersionPage(versionPage);
buildLicensePage(licensePage);

FrameLayout frame = new FrameLayout(this);
frame.addView(root);
drawerScrim = new View(this);
drawerScrim.setBackgroundColor(0x66000000);
drawerScrim.setVisibility(View.GONE);
drawerScrim.setClickable(true);
drawerScrim.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
setDrawerOpen(false);
}
});
frame.addView(drawerScrim, new FrameLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
drawerPanel = new LinearLayout(this);
drawerPanel.setOrientation(LinearLayout.VERTICAL);
drawerPanel.setBackgroundColor(Color.WHITE);
drawerPanel.setVisibility(View.GONE);
TextView drawerHeader = new TextView(this);
drawerHeader.setText("ちょこっとさがって！");
drawerHeader.setTextColor(Color.WHITE);
drawerHeader.setTextSize(18);
drawerHeader.setBackgroundColor(COLOR_BAR);
drawerHeader.setPadding(dp(16), dp(18), dp(16), dp(18));
drawerPanel.addView(drawerHeader);
drawerMenu = new LinearLayout(this);
drawerMenu.setOrientation(LinearLayout.VERTICAL);
drawerPanel.addView(drawerMenu);
FrameLayout.LayoutParams drawerLp = new FrameLayout.LayoutParams(
dp(260), ViewGroup.LayoutParams.MATCH_PARENT);
drawerLp.gravity = Gravity.START;
frame.addView(drawerPanel, drawerLp);
lockContainer = buildLockView();
frame.addView(lockContainer);
setContentView(frame);
rebuildDrawerMenu();
showPage("ダッシュボード");

initializing = false;
updateLockRows();
showLockIfNeeded();
updateTargetAppsSub();
updateTargetRowEnabled();
updateLive();
}

@Override
public void onBackPressed() {
if (drawerPanel != null && drawerPanel.getVisibility() == View.VISIBLE) {
setDrawerOpen(false);
} else if ("対象アプリを選択".equals(currentPage)) {
showPage("ダッシュボード");
} else if ("ライセンス表示".equals(currentPage)) {
showPage("バージョン情報");
} else if (!"ダッシュボード".equals(currentPage)) {
showPage("ダッシュボード");
} else {
super.onBackPressed();
}
}

@Override
protected void onResume() {
super.onResume();
GuardService.uiVisible = true;
// Monitoring was left on but the service is gone (reboot, app update,
// or the resume notification was tapped): a camera foreground service
// can only be created while this activity is visible, so resume here.
// An explicit stop clears the desired state and this does nothing.
if (!GuardService.running && GuardService.monitoringDesired(this)
&& checkSelfPermission(Manifest.permission.CAMERA)
== PackageManager.PERMISSION_GRANTED) {
startGuard(true);
}
if (GuardService.running) {
startService(new Intent(this, GuardService.class)
.setAction(GuardService.ACTION_HIDE_OVERLAY));
}
if (System.currentTimeMillis() < lockGraceUntil) unlocked = true;
showLockIfNeeded();
handler.post(poll);
}

@Override
protected void onPause() {
GuardService.uiVisible = false;
unlocked = false;
handler.removeCallbacks(poll);
super.onPause();
}

// ---------- UI helpers ----------

private int dp(int value) {
return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
}

private TextView sectionHeader(String text) {
TextView tv = new TextView(this);
tv.setText(text);
tv.setTextColor(COLOR_SECTION);
tv.setTextSize(15);
tv.setPadding(dp(16), dp(18), dp(16), dp(6));
return tv;
}

private View divider() {
View v = new View(this);
v.setBackgroundColor(COLOR_DIVIDER);
v.setLayoutParams(new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, 1));
return v;
}

private TextView statusMark() {
TextView tv = new TextView(this);
tv.setTextSize(18);
tv.setPadding(dp(8), 0, 0, 0);
return tv;
}

private LinearLayout rowBase(String title, String subtitle) {
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(Gravity.CENTER_VERTICAL);
row.setPadding(dp(16), dp(10), dp(16), dp(10));
LinearLayout texts = new LinearLayout(this);
texts.setOrientation(LinearLayout.VERTICAL);
TextView t = new TextView(this);
t.setText(title);
t.setTextSize(16);
texts.addView(t);
if (subtitle!= null) {
TextView st = new TextView(this);
st.setText(subtitle);
st.setTextColor(COLOR_SUB);
st.setTextSize(13);
texts.addView(st);
}
row.addView(texts, new LinearLayout.LayoutParams(
0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
return row;
}

private View clickableRow(String title, String subtitle, View right,
View.OnClickListener listener) {
LinearLayout wrap = new LinearLayout(this);
wrap.setOrientation(LinearLayout.VERTICAL);
LinearLayout row = rowBase(title, subtitle);
row.addView(right);
row.setClickable(true);
row.setOnClickListener(listener);
wrap.addView(row);
wrap.addView(divider());
return wrap;
}

private View controlRow(String title, String subtitle, View control) {
LinearLayout wrap = new LinearLayout(this);
wrap.setOrientation(LinearLayout.VERTICAL);
LinearLayout row = rowBase(title, subtitle);
row.addView(control);
wrap.addView(row);
wrap.addView(divider());
return wrap;
}

private View switchRow(String title, String subtitle, boolean checked,
Switch.OnCheckedChangeListener listener) {
Switch sw = new Switch(this);
sw.setChecked(checked);
sw.setOnCheckedChangeListener(listener);
return controlRow(title, subtitle, sw);
}

private Spinner spinner(String[] items, int selection,
AdapterView.OnItemSelectedListener listener) {
Spinner sp = new Spinner(this);
ArrayAdapter<String> adapter = new ArrayAdapter<String>(
this, android.R.layout.simple_spinner_item, items);
adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
sp.setAdapter(adapter);
sp.setSelection(selection);
sp.setOnItemSelectedListener(listener);
return sp;
}

private void popup(String message) {
new AlertDialog.Builder(this)
.setMessage(message)
.setPositiveButton("OK", null)
.show();
}

// ---------- state display ----------

private void updateLive() {
statusView.setText("状態: " + GuardService.status
+ (GuardService.tooClose ? "（ちかすぎるよ！）" : ""));
distanceView.setText(GuardService.estimatedCm > 0
? String.format(Locale.JAPAN, "推定距離: %.0f cm", GuardService.estimatedCm)
: "推定距離: —");
startStopButton.setText(GuardService.running? "監視を停止": "監視を開始");

permCameraView.setText(checkSelfPermission(Manifest.permission.CAMERA)
== PackageManager.PERMISSION_GRANTED? "✅": "❌");
permNotifView.setText(Build.VERSION.SDK_INT < 33
|| checkSelfPermission("android.permission.POST_NOTIFICATIONS")
== PackageManager.PERMISSION_GRANTED? "✅": "❌");
permOverlayView.setText(Settings.canDrawOverlays(this)? "✅": "❌");
permUsageView.setText(hasUsageAccess()? "✅": "❌");
boolean allPermsOk = "✅".equals(permCameraView.getText())
&& "✅".equals(permNotifView.getText())
&& "✅".equals(permOverlayView.getText())
&& "✅".equals(permUsageView.getText());
// All granted -> collapse the four rows into one summary row.
permSummaryRow.setVisibility(allPermsOk ? View.VISIBLE : View.GONE);
permRowsContainer.setVisibility(
!allPermsOk || permExpanded ? View.VISIBLE : View.GONE);
PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
batteryView.setText(pm!= null
&& pm.isIgnoringBatteryOptimizations(getPackageName())? "✅": "—");

if ("デバッグ".equals(currentPage)) {
detailView.setText(String.format(Locale.JAPAN,
"前面アプリ: %s\n顔信頼度: %.2f / ratio: %.3f\n近接: %s / 照度: %s\n"
+ "校正値: ratio=%.3f @ %.0f cm / 警告距離: %.0f cm",
GuardService.foregroundPackage.isEmpty()
? "—": GuardService.foregroundPackage,
GuardService.faceConfidence,
GuardService.currentRatio,
GuardService.proximityCm >= 0
? String.format(Locale.JAPAN, "%.1f cm",
GuardService.proximityCm): "—",
GuardService.lightLux >= 0
? String.format(Locale.JAPAN, "%.0f lux",
GuardService.lightLux): "—",
prefs.getFloat("calibRatio", 0.15f),
prefs.getFloat("calibDistCm", 30f),
prefs.getFloat("thresholdCm", 25f)));
}
}

private void updateTargetRowEnabled() {
boolean enabled = prefs.getBoolean("targetOnly", true);
if (targetRowView != null) {
targetRowView.setEnabled(enabled);
targetRowView.setClickable(enabled);
targetRowView.setAlpha(enabled ? 1f : 0.4f);
}
updateTargetAppsSub();
}

private void updateTargetAppsSub() {
if (!prefs.getBoolean("targetOnly", true)) {
targetAppsSubView.setText("すべてのアプリが対象です（選択は使われません）");
return;
}
Set<String> targets = prefs.getStringSet("targetPackages", null);
if (targets == null || targets.isEmpty()) {
targetAppsSubView.setText("未選択（タップして選ぶ）");
return;
}
PackageManager pm = getPackageManager();
List<String> names = new ArrayList<String>();
for (String pkg: targets) {
names.add(appLabel(pm, pkg));
}
Collections.sort(names);
StringBuilder sb = new StringBuilder();
sb.append(targets.size()).append(" アプリ: ");
for (int i = 0; i < names.size() && i < 5; i++) {
if (i > 0) sb.append("、");
sb.append(names.get(i));
}
if (names.size() > 5) sb.append(" ほか");
targetAppsSubView.setText(sb.toString());
}

private LinearLayout makePage(String name) {
LinearLayout page = new LinearLayout(this);
page.setOrientation(LinearLayout.VERTICAL);
ScrollView scroll = new ScrollView(this);
scroll.addView(page);
scroll.setVisibility(View.GONE);
pageHost.addView(scroll, new FrameLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
pages.put(name, scroll);
return page;
}

private void showPage(String name) {
currentPage = name;
for (java.util.Map.Entry<String, View> e : pages.entrySet()) {
e.getValue().setVisibility(e.getKey().equals(name) ? View.VISIBLE : View.GONE);
}
barTitle.setText(name);
if ("デバッグ".equals(name)) logView.setText(DiagLog.readTail(6000));
setDrawerOpen(false);
}

private void setDrawerOpen(boolean open) {
if (drawerPanel == null) return;
drawerPanel.setVisibility(open ? View.VISIBLE : View.GONE);
drawerScrim.setVisibility(open ? View.VISIBLE : View.GONE);
}

private boolean developerMode() {
return prefs.getBoolean("developerMode", prefs.getBoolean("debugMode", false));
}

private void rebuildDrawerMenu() {
drawerMenu.removeAllViews();
String[] items = developerMode()
? new String[]{"ダッシュボード", "設定", "バージョン情報", "デバッグ"}
: new String[]{"ダッシュボード", "設定", "バージョン情報"};
for (final String item : items) {
TextView tv = new TextView(this);
tv.setText(item);
tv.setTextSize(17);
tv.setPadding(dp(20), dp(14), dp(16), dp(14));
tv.setClickable(true);
tv.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
showPage(item);
}
});
drawerMenu.addView(tv);
drawerMenu.addView(divider());
}
}

private void buildVersionPage(LinearLayout page) {
ImageView icon = new ImageView(this);
try {
icon.setImageDrawable(getPackageManager().getApplicationIcon(getPackageName()));
} catch (Exception ignored) {
}
LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(96), dp(96));
iconLp.gravity = Gravity.CENTER_HORIZONTAL;
iconLp.setMargins(0, dp(24), 0, dp(8));
icon.setLayoutParams(iconLp);
icon.setClickable(true);
icon.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
long now = System.currentTimeMillis();
if (now - lastIconTapAt < 400) {
boolean on = !developerMode();
prefs.edit().putBoolean("developerMode", on).apply();
rebuildDrawerMenu();
popup(on ? "開発者モードを有効にしました。メニューに「デバッグ」が追加されます。"
: "開発者モードを無効にしました。");
if (!on && "デバッグ".equals(currentPage)) showPage("ダッシュボード");
lastIconTapAt = 0;
} else {
lastIconTapAt = now;
}
}
});
page.addView(icon);
TextView name = new TextView(this);
name.setText("ちょこっとさがって！");
name.setTextSize(20);
name.setGravity(Gravity.CENTER);
page.addView(name);
String version = "";
try {
version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
} catch (Exception ignored) {
}
TextView ver = new TextView(this);
ver.setText("バージョン " + version);
ver.setTextColor(COLOR_SUB);
ver.setGravity(Gravity.CENTER);
ver.setPadding(0, dp(4), 0, dp(16));
page.addView(ver);
page.addView(clickableRow("リポジトリ", "github.com/sharkpp/scoot-back", statusMark(),
new View.OnClickListener() {
@Override public void onClick(View v) {
try {
startActivity(new Intent(Intent.ACTION_VIEW,
Uri.parse("https://github.com/sharkpp/scoot-back")));
} catch (Exception e) {
popup("ブラウザを開けませんでした: " + e.getMessage());
}
}
}));
page.addView(clickableRow("ライセンス表示", "MIT License", statusMark(),
new View.OnClickListener() {
@Override public void onClick(View v) {
showPage("ライセンス表示");
}
}));
}

private void buildLicensePage(LinearLayout page) {
TextView tv = new TextView(this);
tv.setText("MIT License\n\n"
+ "Copyright (c) 2026 sharkpp\n\n"
+ "Permission is hereby granted, free of charge, to any person obtaining a copy "
+ "of this software and associated documentation files (the \"Software\"), to deal "
+ "in the Software without restriction, including without limitation the rights "
+ "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell "
+ "copies of the Software, and to permit persons to whom the Software is "
+ "furnished to do so, subject to the following conditions:\n\n"
+ "The above copyright notice and this permission notice shall be included in all "
+ "copies or substantial portions of the Software.\n\n"
+ "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR "
+ "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, "
+ "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE "
+ "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER "
+ "LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, "
+ "OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE "
+ "SOFTWARE.\n\n"
+ "同梱アセットは自作アイコンのみで、第三者ライブラリは使っていません"
+ "（Android標準APIのみ）。");
tv.setTextIsSelectable(true);
tv.setTextSize(13);
tv.setPadding(dp(16), dp(16), dp(16), dp(16));
page.addView(tv);
}

/** App label, falling back to the package id when the label is empty. */
private String appLabel(PackageManager pm, String pkg) {
try {
CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
if (label!= null && label.toString().trim().length() > 0) {
return label.toString().trim();
}
} catch (Exception ignored) {
}
return pkg;
}

// ---------- actions ----------

private void requestOverlayPermission() {
if (Settings.canDrawOverlays(this)) {
popup("オーバーレイ権限は許可済みです。");
return;
}
popup("次に開く画面で「他のアプリの上に重ねて表示」を許可してください。\n\n"
+ "「アプリはアクセスを拒否されました」と出る場合は、サイドロードしたアプリへの"
+ "「制限付き設定」によるブロックです。その場合は:\n"
+ "1. 設定 → アプリ → ちょこっとさがって！ を開く\n"
+ "2. 右上の「︙」→「制限付き設定を許可」を選ぶ（認証あり）\n"
+ "3. もう一度この画面に戻って許可をONにする\n"
+ "の順で解除できます。");
lockGraceUntil = System.currentTimeMillis() + 60000;
startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
Uri.parse("package:" + getPackageName())));
}

private void startGuard(boolean quiet) {
if (checkSelfPermission(Manifest.permission.CAMERA)
!= PackageManager.PERMISSION_GRANTED) {
if (!quiet) popup("先にカメラ権限を許可してください。");
return;
}
GuardService.setMonitoringDesired(this, true);
Intent i = new Intent(this, GuardService.class);
if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
else startService(i);
// Measurement in this app works regardless; warn about what is missing
// for the actual warning function.
StringBuilder missing = new StringBuilder();
if (!Settings.canDrawOverlays(this)) {
missing.append("・オーバーレイ権限がないため警告は表示されません\n");
}
if (prefs.getBoolean("targetOnly", true)) {
Set<String> targets = prefs.getStringSet("targetPackages", null);
if (targets == null || targets.isEmpty()) {
missing.append("・対象アプリが未選択のため、他のアプリでは監視しません\n");
} else if (!hasUsageAccess()) {
missing.append("・使用状況アクセスがないため、対象アプリを判定できません\n");
}
}
if (!quiet && missing.length() > 0) {
popup("監視を開始しました。この画面では距離測定が有効です。\n\n" + missing);
}
}

private void calibrate() {
if (!GuardService.running || GuardService.currentRatio <= 0) {
popup("監視を開始し、顔が検出されている状態（推定距離が表示されている状態）で押してください。");
return;
}
float dist;
try {
dist = Float.parseFloat(calibDistInput.getText().toString());
} catch (Exception e) {
popup("校正距離(cm)を数字で入力してください。");
return;
}
if (dist < 10 || dist > 80) {
popup("校正距離は10〜80cmの範囲で入力してください。");
return;
}
float ratio = GuardService.currentRatio;
prefs.edit()
.putFloat("calibRatio", ratio)
.putFloat("calibDistCm", dist)
.apply();
popup(String.format(Locale.JAPAN,
"校正しました。\n距離 %.0f cm で ratio=%.3f\n以後この値を基準に距離を推定します。",
dist, ratio));
}

private void requestBatteryExemption() {
try {
PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
if (pm!= null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
popup("すでに電池の最適化から除外されています。");
return;
}
lockGraceUntil = System.currentTimeMillis() + 60000;
startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
Uri.parse("package:" + getPackageName())));
} catch (Exception e) {
popup("設定画面を開けませんでした: " + e.getMessage());
}
}

private boolean hasUsageAccess() {
try {
AppOpsManager aom = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
int mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
android.os.Process.myUid(), getPackageName());
return mode == AppOpsManager.MODE_ALLOWED;
} catch (Exception e) {
return false;
}
}

private void requestUsageAccess() {
if (hasUsageAccess()) {
popup("使用状況アクセスは許可済みです。");
return;
}
popup("次に開く画面で「ちょこっとさがって！」を選んで、使用状況へのアクセスを許可してください。\n\n"
+ "「アプリはアクセスを拒否されました」と出る場合は、設定 → アプリ → ちょこっとさがって！ → "
+ "右上の「︙」→「制限付き設定を許可」を先に実行してください。");
try {
lockGraceUntil = System.currentTimeMillis() + 60000;
startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
} catch (Exception e) {
popup("設定画面を開けませんでした: " + e.getMessage());
}
}

private LinearLayout makeFixedPage(String name) {
LinearLayout page = new LinearLayout(this);
page.setOrientation(LinearLayout.VERTICAL);
page.setVisibility(View.GONE);
pageHost.addView(page, new FrameLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
pages.put(name, page);
return page;
}

private void buildPickerPage(LinearLayout page) {
pickerSearch = new EditText(this);
pickerSearch.setHint("アプリ名・パッケージ名で検索");
pickerSearch.setSingleLine(true);
LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
searchLp.setMargins(dp(16), dp(12), dp(16), dp(4));
page.addView(pickerSearch, searchLp);
pickerSearch.addTextChangedListener(new TextWatcher() {
@Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
@Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
@Override public void afterTextChanged(Editable e) {
rebuildPickerList();
}
});
Spinner filter = spinner(new String[]{"すべて", "選択済み", "未選択"}, 0,
new AdapterView.OnItemSelectedListener() {
@Override public void onItemSelected(AdapterView<?> parent, View view,
int position, long id) {
pickerFilter = position;
rebuildPickerList();
}
@Override public void onNothingSelected(AdapterView<?> parent) {}
});
LinearLayout filterRow = new LinearLayout(this);
filterRow.setOrientation(LinearLayout.HORIZONTAL);
filterRow.setGravity(Gravity.CENTER_VERTICAL);
filterRow.setPadding(dp(16), dp(4), dp(16), dp(8));
TextView filterLabel = new TextView(this);
filterLabel.setText("絞り込み");
filterLabel.setTextSize(15);
filterRow.addView(filterLabel, new LinearLayout.LayoutParams(
0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
filterRow.addView(filter);
page.addView(filterRow);
pickerList = new LinearLayout(this);
pickerList.setOrientation(LinearLayout.VERTICAL);
ScrollView scroll = new ScrollView(this);
scroll.addView(pickerList);
page.addView(scroll, new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
}

private void pickTargetApps() {
PackageManager pm = getPackageManager();
Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
List<ResolveInfo> infos = pm.queryIntentActivities(query, 0);
Map<String, String> byPackage = new LinkedHashMap<String, String>();
for (ResolveInfo info : infos) {
String pkg = info.activityInfo.packageName;
if (pkg.equals(getPackageName())) continue;
if (!byPackage.containsKey(pkg)) {
CharSequence label = info.loadLabel(pm);
String name = label == null ? "" : label.toString().trim();
// Empty label -> show the package id instead.
byPackage.put(pkg, name.length() > 0 ? name : pkg);
}
}
pickerApps.clear();
for (Map.Entry<String, String> e : byPackage.entrySet()) {
pickerApps.add(new String[]{e.getKey(), e.getValue()});
}
Collections.sort(pickerApps, new Comparator<String[]>() {
@Override public int compare(String[] a, String[] b) {
return a[1].compareTo(b[1]);
}
});
rebuildPickerList();
showPage("対象アプリを選択");
}

private void rebuildPickerList() {
if (pickerList == null) return;
pickerList.removeAllViews();
String query = pickerSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
Set<String> current = prefs.getStringSet("targetPackages", null);
PackageManager pm = getPackageManager();
int shown = 0;
for (final String[] app : pickerApps) {
final String pkg = app[0];
String name = app[1];
boolean selected = current != null && current.contains(pkg);
if (pickerFilter == 1 && !selected) continue;
if (pickerFilter == 2 && selected) continue;
if (!query.isEmpty()
&& !name.toLowerCase(Locale.ROOT).contains(query)
&& !pkg.toLowerCase(Locale.ROOT).contains(query)) continue;
shown++;
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(Gravity.CENTER_VERTICAL);
row.setPadding(dp(12), dp(8), dp(16), dp(8));
final CheckBox check = new CheckBox(this);
check.setChecked(selected);
row.addView(check);
ImageView icon = new ImageView(this);
try {
icon.setImageDrawable(pm.getApplicationIcon(pkg));
} catch (Exception ignored) {
}
LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(40), dp(40));
iconLp.setMargins(dp(4), 0, dp(12), 0);
row.addView(icon, iconLp);
LinearLayout texts = new LinearLayout(this);
texts.setOrientation(LinearLayout.VERTICAL);
TextView title = new TextView(this);
title.setText(name);
title.setTextSize(16);
texts.addView(title);
if (!name.equals(pkg)) {
TextView sub = new TextView(this);
sub.setText(pkg);
sub.setTextColor(COLOR_SUB);
sub.setTextSize(12);
texts.addView(sub);
}
row.addView(texts, new LinearLayout.LayoutParams(
0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
View.OnClickListener toggle = new View.OnClickListener() {
@Override public void onClick(View v) {
boolean now = !check.isChecked();
check.setChecked(now);
Set<String> set = new HashSet<String>();
Set<String> cur = prefs.getStringSet("targetPackages", null);
if (cur != null) set.addAll(cur);
if (now) set.add(pkg); else set.remove(pkg);
prefs.edit().putStringSet("targetPackages", set).apply();
updateTargetAppsSub();
if (pickerFilter != 0) rebuildPickerList();
}
};
row.setClickable(true);
row.setOnClickListener(toggle);
check.setClickable(false);
pickerList.addView(row);
pickerList.addView(divider());
}
if (shown == 0) {
TextView none = new TextView(this);
none.setText("該当するアプリがありません");
none.setTextColor(COLOR_SUB);
none.setPadding(dp(16), dp(16), dp(16), dp(16));
pickerList.addView(none);
}
}

// ---------- settings lock ----------

private LinearLayout buildLockView() {
LinearLayout lock = new LinearLayout(this);
lock.setOrientation(LinearLayout.VERTICAL);
lock.setGravity(Gravity.CENTER);
lock.setBackgroundColor(Color.WHITE);
lock.setPadding(dp(32), dp(32), dp(32), dp(32));
lock.setClickable(true);
TextView title = new TextView(this);
title.setText("ちょこっとさがって！");
title.setTextSize(24);
title.setGravity(Gravity.CENTER);
lock.addView(title);
lockQuestionView = new TextView(this);
lockQuestionView.setTextSize(20);
lockQuestionView.setGravity(Gravity.CENTER);
lockQuestionView.setPadding(0, dp(24), 0, dp(12));
lock.addView(lockQuestionView);
lockInput = new EditText(this);
lockInput.setInputType(InputType.TYPE_CLASS_NUMBER
| InputType.TYPE_NUMBER_VARIATION_PASSWORD);
lockInput.setGravity(Gravity.CENTER);
lockInput.setTextSize(22);
lock.addView(lockInput);
lockErrorView = new TextView(this);
lockErrorView.setTextColor(0xFFC62828);
lockErrorView.setGravity(Gravity.CENTER);
lockErrorView.setPadding(0, dp(8), 0, dp(8));
lock.addView(lockErrorView);
Button unlockButton = new Button(this);
unlockButton.setText("ロックを外す");
unlockButton.setAllCaps(false);
unlockButton.setTextSize(17);
unlockButton.setTextColor(Color.WHITE);
unlockButton.setBackgroundColor(COLOR_SECTION);
unlockButton.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
tryUnlock();
}
});
lock.addView(unlockButton);
lock.setVisibility(View.GONE);
return lock;
}

private void showLockIfNeeded() {
int mode = prefs.getInt("lockMode", 0);
if (mode == 0 || unlocked) {
lockContainer.setVisibility(View.GONE);
return;
}
lockErrorView.setText("");
lockInput.setText("");
if (mode == 1) {
lockQuestionView.setText("パスコードを入れてね");
} else {
int a = 6 + random.nextInt(4);
int b = 6 + random.nextInt(4);
lockAnswer = a * b;
lockQuestionView.setText(a + " × " + b + " = ?");
}
lockContainer.setVisibility(View.VISIBLE);
}

private void tryUnlock() {
int mode = prefs.getInt("lockMode", 0);
String input = lockInput.getText().toString().trim();
boolean ok = false;
if (mode == 1) {
ok = hashPasscode(input).equals(prefs.getString("passcodeHash", ""));
} else if (mode == 2) {
try {
ok = Integer.parseInt(input) == lockAnswer;
} catch (Exception ignored) {
}
}
if (ok) {
unlocked = true;
lockContainer.setVisibility(View.GONE);
} else {
lockErrorView.setText("ちがうみたい。もう一度どうぞ");
lockInput.setText("");
if (mode == 2) {
int a = 6 + random.nextInt(4);
int b = 6 + random.nextInt(4);
lockAnswer = a * b;
lockQuestionView.setText(a + " × " + b + " = ?");
}
}
}

private void updateLockRows() {
changePasscodeRow.setVisibility(
prefs.getInt("lockMode", 0) == 1 ? View.VISIBLE : View.GONE);
}

private void onLockModeSelected(final int position) {
int current = prefs.getInt("lockMode", 0);
if (position == current) return;
if (position == 1) {
promptSetPasscode(true);
} else {
prefs.edit().putInt("lockMode", position).apply();
updateLockRows();
popup(position == 0 ? "設定ロックをなしにしました。"
: "九九で外れる設定ロックにしました。次に開いたときから有効です。");
}
}

private void promptSetPasscode(final boolean fromModeChange) {
final EditText input = new EditText(this);
input.setInputType(InputType.TYPE_CLASS_NUMBER
| InputType.TYPE_NUMBER_VARIATION_PASSWORD);
input.setHint("4桁の数字");
new AlertDialog.Builder(this)
.setTitle("パスコードを設定")
.setView(input)
.setPositiveButton("OK", new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface dialog, int which) {
final String first = input.getText().toString().trim();
if (first.length() != 4) {
popup("パスコードは4桁の数字で入力してください。");
revertLockSpinner(fromModeChange);
return;
}
final EditText confirm = new EditText(MainActivity.this);
confirm.setInputType(InputType.TYPE_CLASS_NUMBER
| InputType.TYPE_NUMBER_VARIATION_PASSWORD);
confirm.setHint("もう一度入力");
new AlertDialog.Builder(MainActivity.this)
.setTitle("パスコードの確認")
.setView(confirm)
.setPositiveButton("OK", new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface d2, int w2) {
if (!first.equals(confirm.getText().toString().trim())) {
popup("パスコードが一致しませんでした。");
revertLockSpinner(fromModeChange);
return;
}
prefs.edit()
.putInt("lockMode", 1)
.putString("passcodeHash", hashPasscode(first))
.apply();
updateLockRows();
popup("パスコードを設定しました。次に開いたときから有効です。");
}
})
.setNegativeButton("キャンセル", new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface d2, int w2) {
revertLockSpinner(fromModeChange);
}
})
.show();
}
})
.setNegativeButton("キャンセル", new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface dialog, int which) {
revertLockSpinner(fromModeChange);
}
})
.show();
}

private void revertLockSpinner(boolean fromModeChange) {
if (!fromModeChange) return;
initializing = true;
lockSpinner.setSelection(prefs.getInt("lockMode", 0));
initializing = false;
}

private String hashPasscode(String passcode) {
try {
MessageDigest md = MessageDigest.getInstance("SHA-256");
byte[] digest = md.digest(("scootback:" + passcode).getBytes("UTF-8"));
StringBuilder sb = new StringBuilder();
for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b));
return sb.toString();
} catch (Exception e) {
return "";
}
}

private String sensorInventory() {
SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
if (sm == null) return "SensorManager が取得できません";
List<Sensor> list = sm.getSensorList(Sensor.TYPE_ALL);
StringBuilder sb = new StringBuilder();
sb.append("端末: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
.append(" / Android ").append(Build.VERSION.RELEASE)
.append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
sb.append("センサー数: ").append(list.size()).append("\n\n");
for (Sensor s: list) {
sb.append("・").append(s.getName())
.append("\n type=").append(s.getType())
.append(" vendor=").append(s.getVendor())
.append("\n maxRange=").append(s.getMaximumRange())
.append(" resolution=").append(s.getResolution())
.append(" power=").append(s.getPower()).append("mA")
.append(s.isWakeUpSensor()? " wakeup": "")
.append("\n");
}
return sb.toString();
}
}
