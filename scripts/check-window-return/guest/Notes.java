package test.wr.notes;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

public class Notes extends Activity {
    private EditText editor;

    private void report(String event) {
        Log.i("WRGuest", getPackageName() + " task=" + getTaskId() + " pid=" + Process.myPid()
                + " display=" + getDisplay().getDisplayId() + " " + event
                + " draft=" + (editor == null ? "-" : editor.getText()));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        if (getDisplay().getDisplayId() == 0) layout.setPadding(0, 80, 0, 0);
        Button action = new Button(this);
        if (this instanceof Read) {
            editor = new EditText(this);
            editor.setId(30001);
            editor.setSingleLine(true);
            layout.addView(editor, -1, -2);
            action.setText("Open picker");
            action.setOnClickListener(v -> {
                if (editor.length() == 0) editor.setText("FreshDraft");
                report("picker");
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(intent, 61);
            });
        } else {
            action.setText("New draft");
            action.setOnClickListener(v -> startActivity(new Intent(this, Read.class)));
        }
        layout.addView(action, -1, -2);
        setContentView(layout);
        layout.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            int[] p = new int[2];
            action.getLocationOnScreen(p);
            int y = p[1] + action.getHeight() / 2;
            if (editor != null) editor.getLocationOnScreen(p);
            int edit = editor == null ? 0 : p[1] + editor.getHeight() / 2;
            report("controls=" + edit + "," + y + "," + layout.getWidth());
        });
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        report("pickerResult=" + resultCode);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        report("focus=" + focused);
    }

    @Override public void onPause() {
        super.onPause();
        report("pause");
    }
}
