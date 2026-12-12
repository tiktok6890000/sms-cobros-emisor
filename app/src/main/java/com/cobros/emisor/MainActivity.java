package com.cobros.emisor;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telephony.SmsManager;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final String BASE_URL = "https://avisos-cobro-default-rtdb.firebaseio.com/cola_sms";
    private static final int REQ_SMS = 101;

    private boolean activo = false;
    private boolean procesando = false;
    private int enviadosCount = 0;

    private TextView tvEstado;
    private TextView tvContador;
    private TextView tvLog;
    private Button btnToggle;
    private CheckBox cbFlash;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final Runnable cicloEnvio = new Runnable() {
        @Override
        public void run() {
            if (activo && !procesando) {
                verificarYEnviarPendientes();
            }
            if (activo) {
                handler.postDelayed(this, 3000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 64, 48, 64);

        TextView titulo = new TextView(this);
        titulo.setText("Emisor SMS Banco Azteca");
        titulo.setTextColor(Color.parseColor("#34D399"));
        titulo.setTextSize(22f);
        titulo.setPadding(0, 0, 0, 12);
        root.addView(titulo);

        tvEstado = new TextView(this);
        tvEstado.setText("Estado: PAUSADO");
        tvEstado.setTextColor(Color.parseColor("#FBBF24"));
        tvEstado.setTextSize(16f);
        tvEstado.setPadding(0, 0, 0, 12);
        root.addView(tvEstado);

        tvContador = new TextView(this);
        tvContador.setText("Mensajes enviados en sesión: 0");
        tvContador.setTextColor(Color.WHITE);
        tvContador.setTextSize(15f);
        tvContador.setPadding(0, 0, 0, 24);
        root.addView(tvContador);

        cbFlash = new CheckBox(this);
        cbFlash.setText("Modo Flash / Clase 0 (si lo admite el chip)");
        cbFlash.setTextColor(Color.parseColor("#E2E8F0"));
        cbFlash.setPadding(0, 0, 0, 32);
        root.addView(cbFlash);

        btnToggle = new Button(this);
        btnToggle.setText("ACTIVAR EMISOR");
        btnToggle.setBackgroundColor(Color.parseColor("#10B981"));
        btnToggle.setTextColor(Color.parseColor("#020617"));
        btnToggle.setTextSize(16f);
        btnToggle.setGravity(Gravity.CENTER);
        btnToggle.setPadding(24, 32, 24, 32);
        btnToggle.setOnClickListener(v -> alternarEstado());
        root.addView(btnToggle);

        tvLog = new TextView(this);
        tvLog.setText("\nRegistro de actividad:\nListo para iniciar.");
        tvLog.setTextColor(Color.parseColor("#94A3B8"));
        tvLog.setTextSize(13f);
        tvLog.setPadding(0, 32, 0, 0);
        root.addView(tvLog);

        scroll.addView(root);
        setContentView(scroll);

        solicitarPermisoSmsSiFalta();
    }

    private void solicitarPermisoSmsSiFalta() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.SEND_SMS}, REQ_SMS);
        }
    }

    private void alternarEstado() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            solicitarPermisoSmsSiFalta();
            agregarLog("Concede el permiso de SMS para activar.");
            return;
        }

        activo = !activo;
        if (activo) {
            btnToggle.setText("PAUSAR EMISOR");
            btnToggle.setBackgroundColor(Color.parseColor("#F43F5E"));
            btnToggle.setTextColor(Color.WHITE);
            tvEstado.setText("Estado: ACTIVO (escuchando cola_sms)");
            tvEstado.setTextColor(Color.parseColor("#34D399"));
            agregarLog("Emisor activado.");
            handler.post(cicloEnvio);
        } else {
            btnToggle.setText("ACTIVAR EMISOR");
            btnToggle.setBackgroundColor(Color.parseColor("#10B981"));
            btnToggle.setTextColor(Color.parseColor("#020617"));
            tvEstado.setText("Estado: PAUSADO");
            tvEstado.setTextColor(Color.parseColor("#FBBF24"));
            agregarLog("Emisor pausado.");
            handler.removeCallbacks(cicloEnvio);
        }
    }

    private void verificarYEnviarPendientes() {
        procesando = true;
        executor.execute(() -> {
            try {
                String jsonStr = peticionHttp("GET", BASE_URL + ".json", null);
                if (jsonStr != null && !jsonStr.equals("null") && !jsonStr.trim().isEmpty()) {
                    JSONObject rootObj = new JSONObject(jsonStr);
                    Iterator<String> keys = rootObj.keys();
                    while (keys.hasNext() && activo) {
                        String key = keys.next();
                        JSONObject item = rootObj.optJSONObject(key);
                        if (item == null) continue;

                        String estado = item.optString("estado", "");
                        String telefono = item.optString("telefono", "").trim();
                        String mensaje = item.optString("mensaje", "").trim();

                        if ("pendiente".equalsIgnoreCase(estado) && !telefono.isEmpty() && !mensaje.isEmpty()) {
                            boolean enviado = enviarSmsReal(telefono, mensaje, cbFlash.isChecked());
                            if (enviado) {
                                String bodyUpdate = "{\"estado\":\"enviado\"}";
                                peticionHttp("PATCH", BASE_URL + "/" + key + ".json", bodyUpdate);
                                enviadosCount++;
                                runOnUiThread(() -> {
                                    tvContador.setText("Mensajes enviados en sesión: " + enviadosCount);
                                    agregarLog("Enviado a " + telefono);
                                });
                            } else {
                                String bodyError = "{\"estado\":\"error_sms\"}";
                                peticionHttp("PATCH", BASE_URL + "/" + key + ".json", bodyError);
                                runOnUiThread(() -> agregarLog("Fallo al enviar SMS a " + telefono));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                runOnUiThread(() -> agregarLog("Error de conexión: " + e.getMessage()));
            } finally {
                procesando = false;
            }
        });
    }

    private boolean enviarSmsReal(String telefono, String mensaje, boolean flash) {
        try {
            SmsManager smsManager = getSystemService(SmsManager.class);
            if (smsManager == null) {
                smsManager = SmsManager.getDefault();
            }
            if (flash) {
                try {
                    Bundle extras = new Bundle();
                    extras.putInt("android.telephony.extra.MESSAGE_CLASS", 0);
                    smsManager.sendTextMessage(telefono, null, mensaje, null, null);
                    return true;
                } catch (Exception ignored) {
                }
            }
            smsManager.sendTextMessage(telefono, null, mensaje, null, null);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String peticionHttp(String metodo, String urlStr, String bodyJson) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod(metodo);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

        if (bodyJson != null) {
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                byte[] input = bodyJson.getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }
        }

        int code = conn.getResponseCode();
        BufferedReader br = new BufferedReader(
                new InputStreamReader(code >= 400 ? conn.getErrorStream() : conn.getInputStream(), StandardCharsets.UTF_8)
        );
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line);
        }
        br.close();
        conn.disconnect();
        return sb.toString();
    }

    private void agregarLog(String texto) {
        runOnUiThread(() -> {
            String actual = tvLog.getText().toString();
            if (actual.length() > 1500) {
                actual = actual.substring(actual.length() - 1000);
            }
            tvLog.setText(actual + "\n• " + texto);
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        activo = false;
        handler.removeCallbacks(cicloEnvio);
        executor.shutdownNow();
    }
}
