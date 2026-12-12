package com.quickprint.shop;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

/** First screen: where does this shop live? */
public class SetupActivity extends Activity {

    private EditText urlField;
    private TextView status;
    private Button connectBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup);

        urlField = findViewById(R.id.url);
        status = findViewById(R.id.status);
        connectBtn = findViewById(R.id.connect);

        String saved = ShopPrefs.serverUrl(this);
        if (!saved.isEmpty()) urlField.setText(saved);

        connectBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = ShopPrefs.normalise(urlField.getText().toString());
                if (url.isEmpty()) {
                    status.setText("Shop ka address daalo — jaise https://quick-print-shop.onrender.com");
                    return;
                }
                status.setText("Checking " + url + " …");
                connectBtn.setEnabled(false);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String message = ConnectionCheck.test(url);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                connectBtn.setEnabled(true);
                                status.setText(message);
                                if (message.startsWith("OK")) {
                                    ShopPrefs.setServer(SetupActivity.this, url);
                                    setResult(RESULT_OK);
                                    finish();
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        findViewById(R.id.offline).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ShopPrefs.setOffline(SetupActivity.this);
                setResult(RESULT_OK);
                finish();
            }
        });
    }
}
