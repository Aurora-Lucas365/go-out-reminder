package com.gooutreminder.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final int BACKGROUND = 0xfff5f4ec;
    private static final int PAPER = 0xfffffef9;
    private static final int INK = 0xff142f2a;
    private static final int MUTED = 0xff4e655d;
    private static final int TEAL = 0xff17473e;
    private static final int MINT = 0xffcce9d2;
    private static final int BORDER = 0xffdfe5da;
    private static final int LIGHT_ON_TEAL = 0xffdfefe5;

    private static final int REQUEST_LOCATION = 11;
    private static final int REQUEST_NOTIFICATION = 12;
    private static final int REQUEST_SETTINGS = 13;

    private enum Action {
        NONE, SET_HOME, START_MONITORING
    }

    private final Set<String> checkedItems = new HashSet<>();
    private final BroadcastReceiver monitorReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            render();
        }
    };

    private Action pendingAction = Action.NONE;
    private String departureId;
    private boolean bringChecklistIntoView;
    private Integer restoredScrollPosition;
    private ScrollView scroll;
    private LinearLayout content;
    private View wifiSection;
    private View checklistSection;
    private TextView checklistProgress;
    private ViewTreeObserver.OnGlobalLayoutListener restoreScroll;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            ArrayList<String> savedChecks = state.getStringArrayList("checked_items");
            if (savedChecks != null) {
                checkedItems.addAll(savedChecks);
            }
            departureId = state.getString("departure_id");
            pendingAction = Action.values()[state.getInt("pending_action")];
            restoredScrollPosition = state.getInt("scroll_position");
        }
        setupLayout();
        readNotificationIntent(getIntent());
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(GoOutService.ACTION_STATUS_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(monitorReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(monitorReceiver, filter);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    @Override
    protected void onStop() {
        unregisterReceiver(monitorReceiver);
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readNotificationIntent(intent);
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList("checked_items", new ArrayList<>(checkedItems));
        state.putString("departure_id", departureId);
        state.putInt("pending_action", pendingAction.ordinal());
        state.putInt("scroll_position", scroll.getScrollY());
        super.onSaveInstanceState(state);
    }

    private void readNotificationIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(GoOutService.EXTRA_SHOW_CHECKLIST, false)) {
            return;
        }
        String incomingId = intent.getStringExtra(GoOutService.EXTRA_DEPARTURE_ID);
        if (incomingId == null || !incomingId.equals(departureId)) {
            checkedItems.clear();
        }
        departureId = incomingId;
        bringChecklistIntoView = true;
        intent.removeExtra(GoOutService.EXTRA_SHOW_CHECKLIST);
    }

    private void setupLayout() {
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout widthLimit = new FrameLayout(this);
        scroll.addView(widthLimit, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        content = column();
        content.setPadding(dp(22), dp(20), dp(22), dp(28));
        FrameLayout.LayoutParams contentParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        widthLimit.addView(content, contentParams);
        widthLimit.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int availableWidth = right - left;
            int maxWidth = dp(600);
            int desiredWidth = availableWidth > maxWidth ? maxWidth : ViewGroup.LayoutParams.MATCH_PARENT;
            if (contentParams.width != desiredWidth) {
                contentParams.width = desiredWidth;
                content.setLayoutParams(contentParams);
            }
        });

        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return WindowInsets.CONSUMED;
        });
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(lightBars, lightBars);
            }
        }
    }

    private void render() {
        int oldPosition = restoredScrollPosition != null ? restoredScrollPosition : scroll.getScrollY();
        String home = HomeSettings.getHomeSsid(this);
        boolean running = GoOutService.isRunning();
        List<String> items = HomeSettings.getItems(this);
        checkedItems.retainAll(items);
        content.removeAllViews();

        content.addView(header());
        addSection(content, monitorCard(home, running), 22);
        wifiSection = wifiCard(home, running);
        addSection(content, wifiSection, 14);
        checklistSection = itemsSection(items);
        addSection(content, checklistSection, 25);

        ViewTreeObserver observer = scroll.getViewTreeObserver();
        if (restoreScroll != null) {
            observer.removeOnGlobalLayoutListener(restoreScroll);
        }
        restoreScroll = () -> {
            scroll.getViewTreeObserver().removeOnGlobalLayoutListener(restoreScroll);
            restoreScroll = null;
            restoredScrollPosition = null;
            if (bringChecklistIntoView) {
                bringChecklistIntoView = false;
                scroll.scrollTo(0, sectionPosition(checklistSection));
            } else {
                scroll.scrollTo(0, oldPosition);
            }
        };
        observer.addOnGlobalLayoutListener(restoreScroll);
    }

    private View header() {
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = column();
        header.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView title = text("出门提醒", 34, INK, true);
        title.setAccessibilityHeading(true);
        words.addView(title);
        addSection(words, text("离开家中 Wi‑Fi 并切到移动数据时，提醒你带齐物品。", 14, MUTED, false), 7);
        View mark = new DepartureMark(this);
        LinearLayout.LayoutParams badge = new LinearLayout.LayoutParams(dp(51), dp(51));
        badge.setMarginStart(dp(14));
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, badge);
        return header;
    }

    private View monitorCard(String home, boolean running) {
        LinearLayout card = column();
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(shape(TEAL, 23, Color.TRANSPARENT));

        LinearLayout status = row();
        status.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        dot.setBackground(shape(running ? 0xffb5edb0 : 0xffd7b479, 8, Color.TRANSPARENT));
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotParams.setMarginEnd(dp(9));
        status.addView(dot, dotParams);
        TextView label = text(running ? "自动提醒已开启" : "自动提醒未开启", 19, Color.WHITE, true);
        label.setAccessibilityHeading(true);
        status.addView(label);
        card.addView(status);

        String message = monitorMessage(home, running);
        addSection(card, text(message, 14, LIGHT_ON_TEAL, false), 7);

        Button toggle = button(running ? "停止监测" : "开启自动提醒", MINT, TEAL, Color.TRANSPARENT);
        toggle.setOnClickListener(view -> {
            if (GoOutService.isRunning()) {
                GoOutService.stop(this);
                render();
            } else if (HomeSettings.getHomeSsid(this).isEmpty()) {
                scrollTo(wifiSection);
                toast("请先设置家庭 Wi‑Fi。");
            } else {
                begin(Action.START_MONITORING);
            }
        });
        addSection(card, toggle, 14);
        return card;
    }

    private String monitorMessage(String home, boolean running) {
        if (running) {
            return "通知栏会显示运行状态，你可以随时停止。";
        }
        if (home.isEmpty()) {
            return "先设置家庭 Wi‑Fi，再开启自动提醒。";
        }
        if (!WifiConnection.hasRequiredPermissions(this) || !WifiConnection.isLocationEnabled(this)) {
            return "开启时需要允许读取家庭 Wi‑Fi 名称。";
        }
        if (!GoOutService.notificationsAvailable(this)) {
            return "开启时需要允许出门提醒通知。";
        }
        return "开启后，锁屏时也会监听网络切换。";
    }

    private View wifiCard(String home, boolean running) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(14), dp(16), dp(15));
        card.setBackground(shape(PAPER, 20, BORDER));
        TextView title = text("家庭 Wi‑Fi", 18, INK, true);
        title.setAccessibilityHeading(true);
        card.addView(title);
        String label = home.isEmpty() ? "尚未设置。连接家里的 Wi‑Fi 后即可保存。" : home;
        addSection(card, text(label, 14, MUTED, !home.isEmpty()), 6);

        if (running) {
            addSection(card, text("停止监测后可以更换家庭网络。", 13, MUTED, false), 6);
        } else {
            Button bind = button("使用当前 Wi‑Fi", PAPER, TEAL, BORDER);
            bind.setOnClickListener(view -> begin(Action.SET_HOME));
            addSection(card, bind, 11);
        }
        return card;
    }

    private View itemsSection(List<String> items) {
        LinearLayout card = column();
        LinearLayout heading = row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout labels = column();
        heading.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView title = text("随身物品", 22, INK, true);
        title.setAccessibilityHeading(true);
        labels.addView(title);
        checklistProgress = text("", 13, MUTED, false);
        updateProgress(items.size());
        labels.addView(checklistProgress);
        Button add = button("＋ 添加物品", MINT, TEAL, Color.TRANSPARENT);
        add.setOnClickListener(view -> editItem(null));
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        addParams.setMarginStart(dp(10));
        heading.addView(add, addParams);
        card.addView(heading);

        LinearLayout rows = column();
        rows.setPadding(dp(8), dp(2), dp(8), dp(2));
        rows.setBackground(shape(PAPER, 19, BORDER));
        if (items.isEmpty()) {
            TextView empty = text("添加出门时要检查的物品。", 15, MUTED, false);
            empty.setPadding(dp(10), dp(18), dp(10), dp(18));
            rows.addView(empty);
        } else {
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    View divider = new View(this);
                    divider.setBackgroundColor(BORDER);
                    LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                    rule.setMarginStart(dp(8));
                    rule.setMarginEnd(dp(8));
                    rows.addView(divider, rule);
                }
                rows.addView(itemRow(items.get(i), items.size()));
            }
        }
        addSection(card, rows, 10);
        return card;
    }

    private View itemRow(String item, int total) {
        LinearLayout line = row();
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(3), dp(2), dp(3), dp(2));
        CheckBox confirm = new CheckBox(this);
        confirm.setText(item);
        confirm.setTextColor(INK);
        confirm.setTextSize(16);
        confirm.setMinHeight(dp(52));
        confirm.setPadding(0, 0, dp(8), 0);
        confirm.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{TEAL, MUTED}));
        confirm.setChecked(checkedItems.contains(item));
        confirm.setOnCheckedChangeListener((box, checked) -> {
            if (checked) {
                checkedItems.add(item);
            } else {
                checkedItems.remove(item);
            }
            updateProgress(total);
        });
        line.addView(confirm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button edit = button("编辑", PAPER, TEAL, Color.TRANSPARENT);
        edit.setContentDescription("编辑" + item);
        edit.setOnClickListener(view -> editItem(item));
        line.addView(edit);
        return line;
    }

    private void updateProgress(int total) {
        if (total == 0) {
            checklistProgress.setVisibility(View.GONE);
            return;
        }
        checklistProgress.setText("已确认 " + checkedItems.size() + " / " + total);
    }

    private void editItem(String existing) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint("物品名称");
        if (existing != null) {
            input.setText(existing);
            input.setSelectAllOnFocus(true);
        }
        FrameLayout body = new FrameLayout(this);
        body.setPadding(dp(23), dp(9), dp(23), 0);
        body.addView(input, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(existing == null ? "添加物品" : "编辑物品")
                .setView(body)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null);
        if (existing != null) {
            builder.setNeutralButton("删除", (dialog, which) -> removeItem(existing));
        }
        AlertDialog dialog = builder.create();
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (saveItem(existing, input)) {
                dialog.dismiss();
            }
        }));
        dialog.show();
    }

    private boolean saveItem(String existing, EditText input) {
        String name = input.getText().toString().trim();
        List<String> items = new ArrayList<>(HomeSettings.getItems(this));
        if (name.isEmpty()) {
            input.setError("请输入物品名称。");
            return false;
        }
        if (items.contains(name) && !name.equals(existing)) {
            input.setError("清单已经有这件物品。");
            return false;
        }
        int oldIndex = items.indexOf(existing);
        if (oldIndex < 0) {
            items.add(name);
        } else {
            items.set(oldIndex, name);
            if (checkedItems.remove(existing)) {
                checkedItems.add(name);
            }
        }
        HomeSettings.setItems(this, items);
        render();
        return true;
    }

    private void removeItem(String item) {
        List<String> items = new ArrayList<>(HomeSettings.getItems(this));
        items.remove(item);
        checkedItems.remove(item);
        HomeSettings.setItems(this, items);
        render();
    }

    private void begin(Action action) {
        pendingAction = action;
        continueAction();
    }

    private void continueAction() {
        if (pendingAction == Action.NONE) {
            return;
        }
        if (!WifiConnection.hasRequiredPermissions(this)) {
            explain("识别家庭 Wi‑Fi", "安卓需要精确位置权限才能读取 Wi‑Fi 名称。App 用网络切换判断出门。",
                    "继续授权", () -> requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION));
            return;
        }
        if (!WifiConnection.isLocationEnabled(this)) {
            explain("开启系统位置信息", "开启系统位置信息后，安卓才能提供当前 Wi‑Fi 名称。",
                    "打开设置", () -> openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
            return;
        }
        if (pendingAction == Action.START_MONITORING && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            explain("允许提醒通知", "开启通知后，锁屏时可以收到物品提醒，通知栏也会显示运行状态。",
                    "继续授权", () -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATION));
            return;
        }
        if (pendingAction == Action.START_MONITORING && !GoOutService.notificationsAvailable(this)) {
            explain("开启通知", "请在系统设置中开启出门提醒和监测状态通知。", "打开设置", this::openNotificationSettings);
            return;
        }

        Action action = pendingAction;
        pendingAction = Action.NONE;
        if (action == Action.SET_HOME) {
            saveHomeNetwork();
        } else if (!GoOutService.start(this)) {
            toast("暂时无法开启，请检查家庭 Wi‑Fi 和通知设置。");
        }
        render();
    }

    private void saveHomeNetwork() {
        if (GoOutService.isRunning()) {
            toast("停止监测后可以更换家庭网络。");
            return;
        }
        String ssid = WifiConnection.readConnectedSsid(this);
        if (ssid.isEmpty()) {
            toast("请先连接要设为家庭网络的 Wi‑Fi。");
            return;
        }
        HomeSettings.setHomeSsid(this, ssid);
        toast("已保存家庭 Wi‑Fi。");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_LOCATION && !WifiConnection.hasRequiredPermissions(this)) {
            explain("允许精确位置权限", "请在出门提醒的权限设置中允许精确位置，以识别家庭 Wi‑Fi。",
                    "打开设置", this::openAppSettings);
        } else if (requestCode == REQUEST_NOTIFICATION && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            explain("允许提醒通知", "开启通知后才能收到出门提醒。", "打开设置", this::openNotificationSettings);
        } else {
            continueAction();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SETTINGS) {
            return;
        }
        if (WifiConnection.hasRequiredPermissions(this) && WifiConnection.isLocationEnabled(this)
                && (pendingAction != Action.START_MONITORING || GoOutService.notificationsAvailable(this))) {
            scroll.post(this::continueAction);
        } else {
            pendingAction = Action.NONE;
        }
    }

    private void explain(String title, String message, String actionLabel, Runnable action) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("取消", (dialog, which) -> pendingAction = Action.NONE)
                .setOnCancelListener(dialog -> pendingAction = Action.NONE)
                .setPositiveButton(actionLabel, (dialog, which) -> action.run())
                .show();
    }

    private void openAppSettings() {
        openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", getPackageName(), null)));
    }

    private void openNotificationSettings() {
        openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }

    private void openSettings(Intent intent) {
        try {
            startActivityForResult(intent, REQUEST_SETTINGS);
        } catch (ActivityNotFoundException ignored) {
            pendingAction = Action.NONE;
            toast("请从手机的系统设置打开出门提醒的权限页面。");
        }
    }

    private void scrollTo(View section) {
        scroll.smoothScrollTo(0, sectionPosition(section));
    }

    private int sectionPosition(View section) {
        return Math.max(0, section.getTop() - dp(8));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private void addSection(LinearLayout parent, View section, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        parent.addView(section, params);
    }

    private TextView text(String label, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        text.setLineSpacing(dp(1), 1f);
        return text;
    }

    private Button button(String label, int background, int foreground, int border) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(foreground);
        button.setAllCaps(false);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(11), dp(6), dp(11), dp(6));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2717473e),
                shape(background, 12, border), shape(Color.WHITE, 12, Color.TRANSPARENT)));
        return button;
    }

    private GradientDrawable shape(int fill, int radius, int border) {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(fill);
        surface.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT) {
            surface.setStroke(dp(1), border);
        }
        return surface;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class DepartureMark extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();

        DepartureMark(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.scale(getWidth() / 52f, getHeight() / 52f);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(MINT);
            bounds.set(0, 0, 52, 52);
            canvas.drawRoundRect(bounds, 17, 17, ink);

            ink.setColor(TEAL);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(2.4f);
            ink.setStrokeCap(Paint.Cap.ROUND);
            bounds.set(12, 14, 40, 42);
            canvas.drawArc(bounds, 228, 84, false, ink);
            bounds.inset(6, 6);
            canvas.drawArc(bounds, 225, 90, false, ink);
            canvas.drawLine(21, 32, 25, 36, ink);
            canvas.drawLine(25, 36, 33, 27, ink);
            canvas.restore();
        }
    }
}
