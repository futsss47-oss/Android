package com.example.aiphoneassistant;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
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

    private void render() {
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "unique";
        surface = new LinearLayout(this);
        surface.setOrientation(LinearLayout.VERTICAL);
        surface.setPadding(16, 16, 16, 16);
        result = new TextView(this);
        surface.addView(result);
        switch (mode) {
            case "unique":
            case "wrong":
                button("Поиск", "primary");
                break;
            case "duplicate":
                button("Поиск", "primary");
                button("Поиск", "secondary");
                break;
            case "fill":
            case "fill_truncated":
            case "fill_rollback":
                EditText search = new EditText(this);
                search.setHint("Поиск");
                search.setSingleLine();
                search.setShowSoftInputOnFocus(false);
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
