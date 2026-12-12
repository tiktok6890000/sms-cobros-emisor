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
