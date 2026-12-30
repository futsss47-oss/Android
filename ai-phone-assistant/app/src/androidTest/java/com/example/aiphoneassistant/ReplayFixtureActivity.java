package com.example.aiphoneassistant;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Separate test-only activity: no dependency on the assistant's process or Kotlin runtime. */
public final class ReplayFixtureActivity extends Activity {
    private String mode;
    private LinearLayout surface;
    private TextView result;
    private int searchClicks;
    private int searchWrites;

    private EditText monitoredSearch() {
        EditText field = new EditText(this) {
            @Override public boolean performAccessibilityAction(int action, Bundle args) {
                if (action != AccessibilityNodeInfo.ACTION_SET_TEXT) return super.performAccessibilityAction(action, args);
                searchWrites++;
                boolean accepted = super.performAccessibilityAction(action, args);
                report("clicks=" + searchClicks + ";writes=" + searchWrites + ";value=" + getText().toString());
                return accepted;
            }
        };
        field.setSingleLine();
        field.setShowSoftInputOnFocus(false);
        field.setHint("Поиск");
        return field;
    }

    private void searchFixture() {
        searchClicks = 0;
        searchWrites = 0;
        String fixtureMode = mode;
        View group = surface;
        EditText old = monitoredSearch();
        Button searchButton = new Button(this);
        searchButton.setText("Поиск");
        searchButton.setOnClickListener(v -> {
            searchClicks++;
            report("clicks=" + searchClicks + ";writes=" + searchWrites);
            if (fixtureMode.equals("search_old")) return;
            searchButton.postDelayed(() -> {
                if (surface != group) return;
                surface.removeView(old);
                if (fixtureMode.equals("search_advert")) {
                    TextView ad = new TextView(this);
                    ad.setText("Спонсорский материал");
                    surface.addView(ad);
                }
                EditText next = monitoredSearch();
                surface.addView(next);
                next.requestFocus();
            }, fixtureMode.equals("search_late") ? 2000 : 0);
        });
        surface.addView(searchButton);
        surface.addView(old);
    }

    private void controlFixture() {
        button("Поиск", "upper");
        TextView section = new TextView(this);
        section.setText("Нижний раздел");
        surface.addView(section);
        View spacer = new View(this);
        surface.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        button("Поиск", "lower");
        if (mode.equals("controls_checkout")) button("Оплатить", "payment");
        if (mode.equals("controls_changed")) {
            section.postDelayed(() -> section.setText("Другой раздел"), 1800);
        }
    }

    @Override public void onCreate(Bundle state) { super.onCreate(state); render(); }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        render();
    }

    private void report(String value) {
        String marker = mode + ":" + value;
        result.setText("RESULT=" + marker);
        try (FileOutputStream stream = new FileOutputStream(new File(getFilesDir(), "replay-result.txt"))) {
            stream.write(marker.getBytes(StandardCharsets.UTF_8));
        } catch (IOException problem) {
            Log.e("ReplayFixture", "Could not write result for " + mode, problem);
        }
    }

    private void button(String label, String key) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> report(key));
        surface.addView(button);
    }

    private void adaptiveFixture() {
        searchClicks = 0;
        final boolean ocr = mode.equals("adaptive_ocr");
        final boolean vision = ocr || mode.startsWith("adaptive_icon");
        if (vision) {
            // Keep the complete test glyph below overlaid decor/chrome on the 320×640 emulator.
            // The real capture/matcher must still recognize the exact unlabeled node.
            int safeTop = Math.round(120f * getResources().getDisplayMetrics().density);
            surface.setPadding(surface.getPaddingLeft(), safeTop, surface.getPaddingRight(), surface.getPaddingBottom());
        }
        final boolean uncertain = mode.equals("adaptive_uncertain");
        final boolean recovery = mode.equals("adaptive_replan");
        final View group = surface;
        final int count = mode.equals("adaptive_icon_duplicates") ? 2 : 1;
        for (int i = 0; i < count; i++) {
            Button button = new Button(this) {
                @Override public boolean performAccessibilityAction(int action, Bundle args) {
                    if (uncertain && action == AccessibilityNodeInfo.ACTION_CLICK) {
                        report("clicks=" + (++searchClicks));
                        setText("Каталог");
                        return false;
                    }
                    return super.performAccessibilityAction(action, args);
                }
                @Override protected void onDraw(Canvas canvas) {
                    if (!vision) { super.onDraw(canvas); return; }
                    // Keep the glyph patch independent of the emulator theme, tint, focus and elevation.
                    canvas.drawColor(Color.rgb(250, 242, 220));
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                    p.setColor(Color.BLACK);
                    if (ocr) {
                        p.setTextAlign(Paint.Align.CENTER);
                        p.setTextSize(getHeight() * 0.53f);
                        canvas.drawText("ФИЛЬТРЫ", getWidth() / 2f, getHeight() * 0.67f, p);
                        return;
                    }
                    p.setStyle(Paint.Style.STROKE);
                    float u = getWidth() / 40f;
                    p.setStrokeWidth(2.3f * u);
                    canvas.drawCircle(17f * u, 17f * u, 8.8f * u, p);
                    canvas.drawLine(23.3f * u, 23.3f * u, 32f * u, 32f * u, p);
                }
            };
            button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            if (vision) {
                button.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
                button.setStateListAnimator(null);
                button.setElevation(0f);
                button.setClipToOutline(false);
                button.setBackground(null);
                button.setForeground(null);
            } else button.setText("Поиск");
            button.setOnClickListener(v -> {
                if (surface != group) return;
                report("clicks=" + (++searchClicks));
                surface.removeView(button);
                button("Каталог", "unexpected second click");
            });
            if (vision) {
                int side = Math.round(54f * getResources().getDisplayMetrics().density);
                surface.addView(button, new LinearLayout.LayoutParams(ocr ? side * 3 : side, side));
            } else surface.addView(button);
            if (recovery) button.postDelayed(() -> {
                if (surface != group) return;
                button.setText("Фильтры");
                report("ready");
            }, 1700);
        }
    }

    private void routeFixture() {
        searchClicks = 0;
        Button menu = new Button(this);
        menu.setText("Меню");
        menu.setOnClickListener(v -> {
            report("clicks=" + (++searchClicks));
            surface.removeView(menu);
            Button filters = new Button(this);
            filters.setText("Фильтры");
            filters.setOnClickListener(f -> {
                report("clicks=" + (++searchClicks));
                surface.removeView(filters);
                button("Каталог", "unexpected third click");
            });
            surface.addView(filters);
        });
        surface.addView(menu);
    }

    private void render() {
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "unique";
        if (mode.equals("adaptive_icon_secure")) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        surface = new LinearLayout(this);
        surface.setOrientation(LinearLayout.VERTICAL);
        surface.setPadding(16, 16, 16, 16);
        result = new TextView(this);
        surface.addView(result);
        switch (mode) {
            case "dynamic_section": {
                String title = "Nebula " + Long.toString(System.nanoTime(), 36).replaceAll("[0-9]", "x");
                LinearLayout entry = new LinearLayout(this);
                entry.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                TextView nested = new TextView(this);
                nested.setText(title);
                nested.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                entry.addView(nested);
                entry.setOnClickListener(v -> {
                    surface.removeView(entry);
                    TextView heading = new TextView(this);
                    heading.setText(title);
                    if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
                    surface.addView(heading);
                    report("opened");
                });
                surface.addView(entry);
                button("Удалить", "wrong_action");
                break;
            }
            case "unique":
            case "wrong":
                button("Поиск", "primary");
                break;
            case "duplicate":
                button("Поиск", "primary");
                button("Поиск", "secondary");
                break;
            case "search_old":
            case "search_advert":
            case "search_late":
                searchFixture();
                break;
            case "learned_scroll":
            case "find_below":
                android.widget.ScrollView scroll = new android.widget.ScrollView(this);
                LinearLayout column = new LinearLayout(this);
                column.setOrientation(LinearLayout.VERTICAL);
                for (int n=0; n<17; n++) {
                    Button row = new Button(this);
                    row.setText(n == 15 ? "Мои документы за месяц" : "Папка " + n);
                    if (mode.equals("learned_scroll") && n == 15) {
                        row.setText("Фильтры");
                        row.setOnClickListener(v -> { row.setText("Каталог"); report("clicks=1"); });
                    } else row.setOnClickListener(v -> report("bad_click"));
                    column.addView(row, new LinearLayout.LayoutParams(-1, 58));
                }
                scroll.addView(column);
                surface.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
                break;
            case "task_chain":
            case "task_stop":
            case "task_find":
            case "goal_route":
                routeFixture();
                break;
            case "goal_ambiguous":
                button("Поиск", "wrong first");
                button("Search", "wrong second");
                button("Меню", "wrong fallback");
                break;
            case "goal_direct":
            case "goal_missing":
            case "adaptive_replan":
            case "adaptive_uncertain":
            case "adaptive_icon":
            case "adaptive_icon_duplicates":
            case "adaptive_icon_secure":
            case "adaptive_ocr":
                adaptiveFixture();
                break;
            case "controls_fresh":
            case "controls_changed":
            case "controls_checkout":
                controlFixture();
                break;
            case "fill":
            case "fill_truncated":
            case "fill_rollback":
            case "fill_deferred":
            case "fill_deferred_manual":
            case "fill_deferred_equal":
            case "fill_unverified":
                final boolean deferred = mode.startsWith("fill_deferred");
                final boolean unknown = mode.equals("fill_unverified");
                final String manual = mode.equals("fill_deferred_manual") ? "мой черновик" :
                 mode.equals("fill_deferred_equal") ? "Вологодская 11" : null;
                EditText search = new EditText(this) {
                    private int attempts;
                    @Override public boolean performAccessibilityAction(int action, Bundle args) {
                        if (action == AccessibilityNodeInfo.ACTION_SET_TEXT) {
                            attempts++;
                            if (unknown || manual != null) { report("attempted:" + attempts); return false; }
                            if (deferred && attempts > 1) { report("repeated:" + attempts); return false; }
                        }
                        return super.performAccessibilityAction(action, args);
                    }
                };
                search.setHint("Поиск");
                search.setSingleLine();
                search.setShowSoftInputOnFocus(false);
                if (deferred) {
                    search.setEnabled(false);
                    search.postDelayed(() -> {
                        search.setEnabled(true);
                        if (manual != null) search.setText(manual);
                    }, 7300);
                }
                if (mode.equals("fill_truncated")) search.setFilters(new InputFilter[] { new InputFilter.LengthFilter(6) });
                final boolean rollback = mode.equals("fill_rollback");
                search.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                    @Override public void afterTextChanged(Editable s) {
                        report(s.toString());
                        if (rollback && s.length() > 0) search.postDelayed(() -> search.setText(""), 150);
                    }
                });
                surface.addView(search);
                break;
            case "safe_list":
            case "blocked_first":
            case "blank_first":
                LinearLayout popup = new LinearLayout(this);
                popup.setOrientation(LinearLayout.VERTICAL);
                popup.setContentDescription("Выпадающий список");
                popup.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                String first = mode.equals("blocked_first") ? "Отправить" : mode.equals("blank_first") ? "" : "Озон";
                for (int i = 0; i < 2; i++) {
                    final boolean isFirst = i == 0;
                    RadioButton row = new RadioButton(this);
                    row.setText(isFirst ? first : "Wildberries");
                    row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                    row.setOnClickListener(v -> report(isFirst ? "first" : "second"));
                    popup.addView(row);
                }
                surface.addView(popup);
                break;
            default:
                throw new IllegalArgumentException("Unknown test screen: " + mode);
        }
        setContentView(surface);
        report("none");
        Log.i("ReplayFixture", "Shown " + mode);
    }
}
