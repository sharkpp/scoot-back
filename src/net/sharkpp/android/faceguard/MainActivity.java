package net.sharkpp.android.faceguard;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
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
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

public class MainActivity extends Activity {

private SharedPreferences prefs;
private TextView liveView;
private TextView settingsView;
private EditText calibDistInput;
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
int pad = 40;
root.setPadding(pad, pad, pad, pad);

TextView title = new TextView(this);
title.setText("近すぎガード v0.2.2");
title.setTextSize(24);
root.addView(title);

TextView desc = new TextView(this);
desc.setText("前面カメラの顔の大きさ（両目の間隔）から距離を推定し、"
+ "近すぎると警告バナー／黒画面オーバーレイを出します。"
+ "画像は保存も送信もされません。近接センサーは極端に近い場合の補助です。");
root.addView(desc);

liveView = new TextView(this);
liveView.setTextSize(16);
liveView.setPadding(0, 30, 0, 10);
root.addView(liveView);

settingsView = new TextView(this);
settingsView.setTextSize(16);
root.addView(settingsView);

root.addView(button("権限を許可する（カメラ／通知／オーバーレイ）", new View.OnClickListener() {
@Override public void onClick(View v) {
requestPermissionsFlow();
}
}));

root.addView(button("監視を開始", new View.OnClickListener() {
@Override public void onClick(View v) {
startGuard();
}
}));
root.addView(button("監視を停止", new View.OnClickListener() {
@Override public void onClick(View v) {
stopService(new Intent(MainActivity.this, GuardService.class));
popup("監視を停止しました。");
}
}));

root.addView(button("対象アプリを選ぶ（そのアプリの使用中だけ監視）", new View.OnClickListener() {
@Override public void onClick(View v) {
pickTargetApps();
}
}));
root.addView(button("監視範囲を変える（選んだアプリだけ／すべてのアプリ）", new View.OnClickListener() {
@Override public void onClick(View v) {
boolean on = !prefs.getBoolean("targetOnly", true);
prefs.edit().putBoolean("targetOnly", on).apply();
updateSettings();
popup(on ? "選んだアプリの使用中だけ監視します。" : "すべてのアプリで監視します。");
}
}));
root.addView(button("使用状況アクセスを許可する（前面アプリ判定に必要）", new View.OnClickListener() {
@Override public void onClick(View v) {
requestUsageAccess();
}
}));

TextView calibLabel = new TextView(this);
calibLabel.setText("\n校正: 監視中に、基準にしたい距離で顔を向けてボタンを押してください。");
root.addView(calibLabel);
calibDistInput = new EditText(this);
calibDistInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
calibDistInput.setText(String.valueOf((int) prefs.getFloat("calibDistCm", 30f)));
calibDistInput.setHint("校正時の距離(cm)");
root.addView(calibDistInput);
root.addView(button("この距離で校正する", new View.OnClickListener() {
@Override public void onClick(View v) {
calibrate();
}
}));

root.addView(button("警告距離を変える（現在値±）", new View.OnClickListener() {
@Override public void onClick(View v) {
cycleThreshold();
}
}));
root.addView(button("警告方式を変える（バナー／黒画面／段階）", new View.OnClickListener() {
@Override public void onClick(View v) {
int mode = (prefs.getInt("mode", 2) + 1) % 3;
prefs.edit().putInt("mode", mode).apply();
updateSettings();
popup("警告方式: " + modeName(mode));
}
}));
root.addView(button("近接センサー補助 ON/OFF", new View.OnClickListener() {
@Override public void onClick(View v) {
boolean on =!prefs.getBoolean("proximityAssist", true);
prefs.edit().putBoolean("proximityAssist", on).apply();
updateSettings();
popup("近接センサー補助: " + (on? "ON": "OFF"));
}
}));
root.addView(button("警告時の振動 ON/OFF", new View.OnClickListener() {
@Override public void onClick(View v) {
boolean on =!prefs.getBoolean("vibrate", true);
prefs.edit().putBoolean("vibrate", on).apply();
updateSettings();
popup("振動: " + (on? "ON": "OFF"));
}
}));
root.addView(button("電池の最適化から除外する（任意）", new View.OnClickListener() {
@Override public void onClick(View v) {
requestBatteryExemption();
}
}));

TextView sensorTitle = new TextView(this);
sensorTitle.setText("\n--- この端末のセンサー一覧 ---");
sensorTitle.setTextSize(18);
root.addView(sensorTitle);
TextView sensors = new TextView(this);
sensors.setText(sensorInventory());
sensors.setTextIsSelectable(true);
root.addView(sensors);

TextView logTitle = new TextView(this);
logTitle.setText("\n--- 診断ログ（長押しでコピー可）---");
logTitle.setTextSize(18);
root.addView(logTitle);
final TextView logView = new TextView(this);
logView.setText(DiagLog.readTail(6000));
logView.setTextIsSelectable(true);
logView.setTextSize(12);
root.addView(logView);
root.addView(button("診断ログを更新", new View.OnClickListener() {
@Override public void onClick(View v) {
logView.setText(DiagLog.readTail(6000));
}
}));
root.addView(button("診断ログを消す", new View.OnClickListener() {
@Override public void onClick(View v) {
DiagLog.clear();
logView.setText("(ログなし)");
}
}));

ScrollView scroll = new ScrollView(this);
scroll.addView(root);
setContentView(scroll);
updateSettings();
}

@Override
protected void onResume() {
super.onResume();
handler.post(poll);
}

@Override
protected void onPause() {
handler.removeCallbacks(poll);
super.onPause();
}

private Button button(String text, View.OnClickListener listener) {
Button b = new Button(this);
b.setText(text);
b.setAllCaps(false);
b.setOnClickListener(listener);
return b;
}

private void popup(String message) {
new AlertDialog.Builder(this)
.setMessage(message)
.setPositiveButton("OK", null)
.show();
}

private String modeName(int mode) {
if (mode == 0) return "警告バナーのみ";
if (mode == 1) return "黒画面のみ";
return "バナー→3秒後に黒画面";
}

private void updateSettings() {
Set<String> targets = prefs.getStringSet("targetPackages", null);
settingsView.setText(String.format(Locale.JAPAN,
"監視範囲: %s（対象 %d アプリ）\n警告距離: %.0f cm 未満\n警告方式: %s\n近接補助: %s / 振動: %s\n校正値: ratio=%.3f @ %.0f cm",
prefs.getBoolean("targetOnly", true) ? "選んだアプリだけ" : "すべてのアプリ",
targets == null ? 0 : targets.size(),
prefs.getFloat("thresholdCm", 25f),
modeName(prefs.getInt("mode", 2)),
prefs.getBoolean("proximityAssist", true)? "ON": "OFF",
prefs.getBoolean("vibrate", true)? "ON": "OFF",
prefs.getFloat("calibRatio", 0.15f),
prefs.getFloat("calibDistCm", 30f)));
}

private void updateLive() {
String est = GuardService.estimatedCm > 0
? String.format(Locale.JAPAN, "%.0f cm", GuardService.estimatedCm): "—";
liveView.setText(String.format(Locale.JAPAN,
"状態: %s%s\n前面アプリ: %s\n推定距離: %s（顔信頼度 %.2f, ratio %.3f）\n近接: %s / 照度: %s",
GuardService.status,
GuardService.tooClose ? "【近すぎ】" : "",
GuardService.foregroundPackage.isEmpty() ? "—" : GuardService.foregroundPackage,
est,
GuardService.faceConfidence,
GuardService.currentRatio,
GuardService.proximityCm >= 0
? String.format(Locale.JAPAN, "%.1f cm", GuardService.proximityCm): "—",
GuardService.lightLux >= 0
? String.format(Locale.JAPAN, "%.0f lux", GuardService.lightLux): "—"));
}

private void requestPermissionsFlow() {
boolean cameraOk = checkSelfPermission(Manifest.permission.CAMERA)
== PackageManager.PERMISSION_GRANTED;
boolean notifOk = Build.VERSION.SDK_INT < 33
|| checkSelfPermission("android.permission.POST_NOTIFICATIONS")
== PackageManager.PERMISSION_GRANTED;
if (!cameraOk ||!notifOk) {
if (Build.VERSION.SDK_INT >= 33) {
requestPermissions(new String[]{
Manifest.permission.CAMERA,
"android.permission.POST_NOTIFICATIONS"}, 1);
} else {
requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
}
return;
}
if (Build.VERSION.SDK_INT >= 23 &&!Settings.canDrawOverlays(this)) {
popup("次に開く画面で「他のアプリの上に重ねて表示」を許可してください。\n\n"
+ "「アプリはアクセスを拒否されました」と出る場合は、サイドロードしたアプリへの"
+ "「制限付き設定」によるブロックです。その場合は:\n"
+ "1. 設定 → アプリ → 近すぎガード を開く\n"
+ "2. 右上の「︙」→「制限付き設定を許可」を選ぶ（認証あり）\n"
+ "3. もう一度この画面に戻って許可をONにする\n"
+ "の順で解除できます。");
Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
Uri.parse("package:" + getPackageName()));
startActivity(i);
return;
}
popup("必要な権限はそろっています。");
}

private void startGuard() {
if (checkSelfPermission(Manifest.permission.CAMERA)
!= PackageManager.PERMISSION_GRANTED) {
popup("先にカメラ権限を許可してください。");
return;
}
if (Build.VERSION.SDK_INT >= 23 &&!Settings.canDrawOverlays(this)) {
popup("先にオーバーレイ権限（他のアプリの上に重ねて表示）を許可してください。\n\n"
+ "「アプリはアクセスを拒否されました」と出る場合は、設定 → アプリ → 近すぎガード → "
+ "右上の「︙」→「制限付き設定を許可」を先に実行してください。");
return;
}
if (prefs.getBoolean("targetOnly", true)) {
Set<String> targets = prefs.getStringSet("targetPackages", null);
if (targets == null || targets.isEmpty()) {
popup("先に「対象アプリを選ぶ」で、監視するアプリを選んでください。");
return;
}
if (!hasUsageAccess()) {
popup("前面アプリの判定に「使用状況アクセス」が必要です。先に許可してください。");
return;
}
}
Intent i = new Intent(this, GuardService.class);
if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
else startService(i);
popup("監視を開始しました。対象アプリを使っている間だけ前面カメラで距離を見ます。"
+ "カメラ使用中インジケーターが表示されます。");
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
updateSettings();
popup(String.format(Locale.JAPAN,
"校正しました。\n距離 %.0f cm で ratio=%.3f\n以後この値を基準に距離を推定します。",
dist, ratio));
}

private void cycleThreshold() {
final float[] options = {15f, 20f, 25f, 30f, 35f, 40f};
String[] labels = new String[options.length];
for (int i = 0; i < options.length; i++) {
labels[i] = String.format(Locale.JAPAN, "%.0f cm 未満で警告", options[i]);
}
new AlertDialog.Builder(this)
.setTitle("警告距離")
.setItems(labels, new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface dialog, int which) {
prefs.edit().putFloat("thresholdCm", options[which]).apply();
updateSettings();
popup("警告距離: " + labels[which]);
}
})
.setNegativeButton("キャンセル", null)
.show();
}

private void requestBatteryExemption() {
try {
PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
if (pm!= null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
popup("すでに電池の最適化から除外されています。");
return;
}
Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
Uri.parse("package:" + getPackageName()));
startActivity(i);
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
popup("次に開く画面で「近すぎガード」を選んで、使用状況へのアクセスを許可してください。\n\n"
+ "「アプリはアクセスを拒否されました」と出る場合は、設定 → アプリ → 近すぎガード → "
+ "右上の「︙」→「制限付き設定を許可」を先に実行してください。");
try {
startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
} catch (Exception e) {
popup("設定画面を開けませんでした: " + e.getMessage());
}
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
byPackage.put(pkg, info.loadLabel(pm).toString());
}
}
final List<String> packages = new ArrayList<String>(byPackage.keySet());
Collections.sort(packages, new Comparator<String>() {
@Override public int compare(String a, String b) {
return byPackage.get(a).compareTo(byPackage.get(b));
}
});
String[] labels = new String[packages.size()];
final boolean[] checked = new boolean[packages.size()];
Set<String> current = prefs.getStringSet("targetPackages", null);
for (int i = 0; i < packages.size(); i++) {
labels[i] = byPackage.get(packages.get(i));
checked[i] = current != null && current.contains(packages.get(i));
}
new AlertDialog.Builder(this)
.setTitle("監視するアプリを選ぶ")
.setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() {
@Override public void onClick(DialogInterface dialog, int which, boolean isChecked) {
checked[which] = isChecked;
}
})
.setPositiveButton("OK", new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface dialog, int which) {
Set<String> selected = new HashSet<String>();
for (int i = 0; i < packages.size(); i++) {
if (checked[i]) selected.add(packages.get(i));
}
prefs.edit().putStringSet("targetPackages", selected).apply();
updateSettings();
popup("対象アプリを " + selected.size() + " 件選びました。"
+ (selected.isEmpty() ? "\n未選択だと監視は始まりません。" : ""));
}
})
.setNegativeButton("キャンセル", null)
.show();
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
