package com.cobros.emisor;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Intent;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    // Cambia esta URL por tu propio endpoint/API cuando lo tengas listo.
    // Déjala vacía ("") para operar sin intentar conectarse a ningún servidor externo.
    private static final String BASE_URL = "";
    private static final String QUEUE_PATH = "cola_sms";
    private static final long POLL_INTERVAL_MS = 5000L;
    private static final int SMS_PERMISSION_REQUEST = 101;

    private TextView tvEstado;
    private TextView tvContador;
    private TextView tvRegistro;
    private CheckBox cbFlash;
    private Button btnToggle;

    private boolean emisorActivo = false;
    private int enviadosEnSesion = 0;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!emisorActivo) {
                return;
            }
            consultarColaRemota();
            mainHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0D1321"));
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView tvTitulo = new TextView(this);
        tvTitulo.setText("Emisor SMS Banco Azteca");
        tvTitulo.setTextColor(Color.parseColor("#2EC4B6"));
        tvTitulo.setTextSize(22f);
        tvTitulo.setPadding(0, 0, 0, dp(10));
        root.addView(tvTitulo);

        tvEstado = new TextView(this);
        tvEstado.setText("Estado: INACTIVO");
        tvEstado.setTextColor(Color.parseColor("#A8DADC"));
        tvEstado.setTextSize(16f);
        tvEstado.setPadding(0, 0, 0, dp(8));
        root.addView(tvEstado);

        tvContador = new TextView(this);
        tvContador.setText("Mensajes enviados en sesión: 0");
        tvContador.setTextColor(Color.WHITE);
        tvContador.setTextSize(16f);
        tvContador.setPadding(0, 0, 0, dp(16));
        root.addView(tvContador);

        cbFlash = new CheckBox(this);
        cbFlash.setText("Modo Flash / Clase 0 (si lo admite el chip)");
        cbFlash.setTextColor(Color.WHITE);
        cbFlash.setTextSize(15f);
        cbFlash.setChecked(true);
        cbFlash.setPadding(0, 0, 0, dp(16));
        root.addView(cbFlash);

        btnToggle = new Button(this);
        btnToggle.setText("ACTIVAR EMISOR");
        btnToggle.setTextColor(Color.WHITE);
        btnToggle.setBackgroundColor(Color.parseColor("#2EC4B6"));
        btnToggle.setTextSize(16f);
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
        );
        btnParams.setMargins(0, 0, 0, dp(20));
        btnToggle.setLayoutParams(btnParams);
        btnToggle.setGravity(Gravity.CENTER);
        btnToggle.setOnClickListener(v -> {
            if (emisorActivo) {
                detenerEmisor();
            } else {
                iniciarEmisor();
            }
        });
        root.addView(btnToggle);

        TextView tvEncabezadoLog = new TextView(this);
        tvEncabezadoLog.setText("Registro de actividad:\nListo para iniciar.");
        tvEncabezadoLog.setTextColor(Color.parseColor("#CBD5E1"));
        tvEncabezadoLog.setTextSize(14f);
        tvEncabezadoLog.setPadding(0, 0, 0, dp(6));
        root.addView(tvEncabezadoLog);

        ScrollView scrollLog = new ScrollView(this);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
        );
        scrollLog.setLayoutParams(scrollParams);

        tvRegistro = new TextView(this);
        tvRegistro.setTextColor(Color.parseColor("#E2E8F0"));
        tvRegistro.setTextSize(13f);
        scrollLog.addView(tvRegistro);
        root.addView(scrollLog);

        setContentView(root);
        solicitarPermisosSiFaltan();
    }

    private void solicitarPermisosSiFaltan() {
        boolean tieneSms = ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                == PackageManager.PERMISSION_GRANTED;
        boolean tienePhone = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;

        if (!tieneSms || !tienePhone) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE},
                    SMS_PERMISSION_REQUEST
            );
        }
    }

    private void iniciarEmisor() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            solicitarPermisosSiFaltan();
            agregarLog("Concede el permiso de SMS para activar el emisor.");
            return;
        }

        emisorActivo = true;
        tvEstado.setText("Estado: ACTIVO (escuchando " + QUEUE_PATH + ")");
        tvEstado.setTextColor(Color.parseColor("#2EC4B6"));
        btnToggle.setText("PAUSAR EMISOR");
        btnToggle.setBackgroundColor(Color.parseColor("#E63946"));
        agregarLog("Emisor activado.");

        if (BASE_URL == null || BASE_URL.trim().isEmpty()) {
            agregarLog("Sin servidor configurado (BASE_URL vacía). Esperando configuración.");
            return;
        }

        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.post(pollRunnable);
    }

    private void detenerEmisor() {
        emisorActivo = false;
        mainHandler.removeCallbacks(pollRunnable);
        tvEstado.setText("Estado: INACTIVO");
        tvEstado.setTextColor(Color.parseColor("#A8DADC"));
        btnToggle.setText("ACTIVAR EMISOR");
        btnToggle.setBackgroundColor(Color.parseColor("#2EC4B6"));
        agregarLog("Emisor pausado.");
    }

    private void consultarColaRemota() {
        executor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                String limpia = BASE_URL.endsWith("/")
                        ? BASE_URL.substring(0, BASE_URL.length() - 1)
                        : BASE_URL;
                URL url = new URL(limpia + "/" + QUEUE_PATH + ".json");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);

                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    agregarLog("Respuesta HTTP " + code + " al consultar " + QUEUE_PATH + ".");
                    return;
                }

                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)
                );
                StringBuilder sb = new StringBuilder();
                String linea;
                while ((linea = reader.readLine()) != null) {
                    sb.append(linea);
                }
                reader.close();

                String cuerpo = sb.toString().trim();
                if (cuerpo.isEmpty() || cuerpo.equals("null")) {
                    return;
                }

                procesarRespuestaCola(cuerpo);
            } catch (Exception e) {
                agregarLog("Error de conexión: " + e.getMessage());
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });
    }

    private void procesarRespuestaCola(String cuerpo) {
        try {
            if (cuerpo.startsWith("{")) {
                JSONObject obj = new JSONObject(cuerpo);
                Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject item = obj.optJSONObject(key);
                    if (item != null) {
                        enviarItemSms(item);
                    }
                }
            } else if (cuerpo.startsWith("[")) {
                JSONArray arr = new JSONArray(cuerpo);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) {
                        enviarItemSms(item);
                    }
                }
            }
        } catch (Exception e) {
            agregarLog("Error al leer datos de cola: " + e.getMessage());
        }
    }

    private void enviarItemSms(JSONObject item) {
        String telefono = item.optString("telefono", "").trim();
        String mensaje = item.optString("mensaje", "").trim();
        String estado = item.optString("estado", "pendiente").trim();

        if (!estado.equalsIgnoreCase("pendiente") || telefono.isEmpty() || mensaje.isEmpty()) {
            return;
        }

        try {
            SmsManager smsManager = SmsManager.getDefault();
            PendingIntent sentIntent = null;

            if (cbFlash.isChecked()) {
                // Intento de envío Clase 0 / Flash vía intent extra si el firmware/operador lo soporta
                Intent flashIntent = new Intent("com.cobros.emisor.SMS_FLASH");
                flashIntent.putExtra("pdu_class", 0);
                sentIntent = PendingIntent.getBroadcast(
                        this,
                        telefono.hashCode(),
                        flashIntent,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                );
            }

            smsManager.sendTextMessage(telefono, null, mensaje, sentIntent, null);

            mainHandler.post(() -> {
                enviadosEnSesion++;
                tvContador.setText("Mensajes enviados en sesión: " + enviadosEnSesion);
                agregarLog("SMS enviado a " + telefono + (cbFlash.isChecked() ? " [Clase 0]" : ""));
            });
        } catch (Exception e) {
            agregarLog("Error enviando SMS a " + telefono + ": " + e.getMessage());
        }
    }

    private void agregarLog(String texto) {
        mainHandler.post(() -> {
            String actual = tvRegistro.getText().toString();
            String nuevaLinea = "• " + texto;
            tvRegistro.setText(actual.isEmpty() ? nuevaLinea : nuevaLinea + "\n" + actual);
        });
    }

    private int dp(int valor) {
        return Math.round(valor * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        emisorActivo = false;
        mainHandler.removeCallbacks(pollRunnable);
        executor.shutdownNow();
        super.onDestroy();
    }
}
