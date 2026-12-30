package com.cardash.launcher;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends AppCompatActivity implements LocationListener, ObdManager.Listener {

    private static final String PREFS = "prado_cockpit_prefs";
    private static final String KEY_NAME = "driver_name";
    private static final String KEY_PHRASE = "welcome_phrase";
    private static final String KEY_CAR_TITLE = "car_title";
    private static final String KEY_CAR_SUB = "car_subtitle";
    private static final String KEY_OUTSIDE = "outside_temp";
    private static final String KEY_TTS = "tts_enabled";
    private static final String KEY_CHIME = "chime_enabled";
    private static final String KEY_OBD_ADDR = "obd_address";
    private static final String CUSTOM_CAR_FILE = "custom_car.jpg";
    private static final int REQ_PERMS = 101;
    private static final int REQ_PICK_CAR = 202;

    private TextView tvClock, tvStatusIcons, tvCarTitle, tvCarSubtitle;
    private TextView tvStat1Val, tvStat1Lbl, tvStat2Val, tvStat2Lbl, tvStat3Val, tvStat3Lbl;
    private TextView tvVoltage, tvVoltLbl, tvSpeedMini, tvWelcomeName, tvWelcomeSub;
    private ImageView ivCarHero, ivBootCar, ivBootLogo;
    private View welcomeOverlay, bootCarStage;
    private SeekBar seekVolume;

    private SharedPreferences prefs;
    private LocationManager locationManager;
    private AudioManager audioManager;
    private ObdManager obdManager;
    private TextToSpeech tts;
    private boolean obdConnected = false;
    private boolean obdProvidingSpeed = false;
    private long bootTimestamp = System.currentTimeMillis();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat dayFmt = new SimpleDateFormat("EEE dd", Locale.getDefault());
    private final SimpleDateFormat monthFmt = new SimpleDateFormat("MMMM", Locale.getDefault());

    private final Runnable uiTick = new Runnable() {
        @Override
        public void run() {
            Date now = new Date();
            tvClock.setText(timeFmt.format(now));
            if (!obdConnected) {
                long mins = (System.currentTimeMillis() - bootTimestamp) / 60000L;
                tvStat1Val.setText(mins + " min");
                tvStat1Lbl.setText("DRIVE TIME");
                tvStat2Val.setText(dayFmt.format(now));
                tvStat2Lbl.setText(monthFmt.format(now).toUpperCase(Locale.getDefault()));
                tvStat3Val.setText(prefs.getString(KEY_OUTSIDE, "22°C"));
                tvStat3Lbl.setText("OUTSIDE");
            }
            handler.postDelayed(this, 15000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        obdManager = new ObdManager(this);

        tvClock = findViewById(R.id.tvClock);
        tvStatusIcons = findViewById(R.id.tvStatusIcons);
        tvCarTitle = findViewById(R.id.tvCarTitle);
        tvCarSubtitle = findViewById(R.id.tvCarSubtitle);
        tvStat1Val = findViewById(R.id.tvStat1Val);
        tvStat1Lbl = findViewById(R.id.tvStat1Lbl);
        tvStat2Val = findViewById(R.id.tvStat2Val);
        tvStat2Lbl = findViewById(R.id.tvStat2Lbl);
        tvStat3Val = findViewById(R.id.tvStat3Val);
        tvStat3Lbl = findViewById(R.id.tvStat3Lbl);
        tvVoltage = findViewById(R.id.tvVoltage);
        tvVoltLbl = findViewById(R.id.tvVoltLbl);
        tvSpeedMini = findViewById(R.id.tvSpeedMini);
        tvWelcomeName = findViewById(R.id.tvWelcomeName);
        tvWelcomeSub = findViewById(R.id.tvWelcomeSub);
        ivCarHero = findViewById(R.id.ivCarHero);
        ivBootCar = findViewById(R.id.ivBootCar);
        ivBootLogo = findViewById(R.id.ivBootLogo);
        welcomeOverlay = findViewById(R.id.welcomeOverlay);
        bootCarStage = findViewById(R.id.bootCarStage);
        seekVolume = findViewById(R.id.seekVolume);

        loadSavedCarImage();
        applySavedLabels();
        setupControls();
        setupVolumeSlider();
        runBootSequence();
        requestNeededPermissions();

        handler.post(uiTick);
    }

    private void loadSavedCarImage() {
        File custom = new File(getFilesDir(), CUSTOM_CAR_FILE);
        if (custom.exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(custom.getAbsolutePath());
            if (bmp != null) {
                ivCarHero.setImageBitmap(bmp);
                ivBootCar.setImageBitmap(bmp);
            }
        }
    }

    private String getTimeOfDay() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 12) return "GOOD MORNING";
        if (h < 17) return "GOOD AFTERNOON";
        return "GOOD EVENING";
    }

    private void applySavedLabels() {
        String name = prefs.getString(KEY_NAME, "Driver").trim();
        if (name.isEmpty()) name = "Driver";
        String phrase = prefs.getString(KEY_PHRASE, "Welcome aboard").trim();
        if (phrase.isEmpty()) phrase = "Welcome aboard";

        tvWelcomeName.setText(phrase + ", " + name);
        tvWelcomeSub.setText(getTimeOfDay() + " · ALL SYSTEMS READY");
        tvCarTitle.setText(prefs.getString(KEY_CAR_TITLE, "PRADO"));
        tvCarSubtitle.setText(prefs.getString(KEY_CAR_SUB, "TOYOTA LAND CRUISER"));
        if (!obdConnected) {
            tvStat3Val.setText(prefs.getString(KEY_OUTSIDE, "22°C"));
        }
    }

    /**
     * 4-stage cinematic boot sequence:
     * 1) Toyota chrome emblem fade-in
     * 2) Transition to Land Cruiser Prado hero reveal
     * 3) Cabin welcome chime + TTS voice greeting
     * 4) Smooth entry into cockpit
     */
    private void runBootSequence() {
        welcomeOverlay.setVisibility(View.VISIBLE);
        welcomeOverlay.setAlpha(1f);
        ivBootLogo.setAlpha(0f);
        bootCarStage.setAlpha(0f);

        welcomeOverlay.setOnClickListener(v -> hideWelcomeOverlay());

        ivBootLogo.animate().alpha(1f).setDuration(800).start();

        handler.postDelayed(() -> {
            ivBootLogo.animate().alpha(0f).setDuration(550).start();
            bootCarStage.animate().alpha(1f).setDuration(900).start();
            playBootWelcomeSound();
        }, 1800);

        handler.postDelayed(this::hideWelcomeOverlay, 6800);
    }

    private void hideWelcomeOverlay() {
        if (welcomeOverlay.getVisibility() == View.VISIBLE) {
            welcomeOverlay.animate().alpha(0f).setDuration(450)
                    .withEndAction(() -> welcomeOverlay.setVisibility(View.GONE))
                    .start();
        }
    }

    private void playBootWelcomeSound() {
        if (prefs.getBoolean(KEY_CHIME, true)) {
            new Thread(() -> {
                try {
                    ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 65);
                    tg.startTone(ToneGenerator.TONE_PROP_ACK, 180);
                    Thread.sleep(220);
                    tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 260);
                    Thread.sleep(320);
                    tg.release();
                } catch (Exception ignored) {
                }
            }).start();
        }

        if (prefs.getBoolean(KEY_TTS, true)) {
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    tts.setLanguage(Locale.getDefault());
                    String phrase = prefs.getString(KEY_PHRASE, "Welcome aboard");
                    String name = prefs.getString(KEY_NAME, "Driver");
                    String speech = phrase + ", " + name + ". Please fasten your seatbelt. Ready for takeoff.";
                    handler.postDelayed(() -> {
                        if (tts != null) {
                            tts.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "boot_welcome");
                        }
                    }, 550);
                }
            });
        }
    }

    private void setupVolumeSlider() {
        if (audioManager == null) return;
        int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        seekVolume.setMax(maxVol);
        seekVolume.setProgress(curVol);
        seekVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void dispatchMediaKey(int keyCode) {
        if (audioManager == null) return;
        audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
    }

    private void setupControls() {
        View.OnClickListener openMaps = v ->
                launchPackageOrFallback("com.google.android.apps.maps",
                        new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")));
        findViewById(R.id.btnNavRail).setOnClickListener(openMaps);
        findViewById(R.id.cardMaps).setOnClickListener(openMaps);

        View.OnClickListener openMusic = v ->
                launchPackageOrFallback("com.spotify.music",
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC));
        findViewById(R.id.btnMusicRail).setOnClickListener(openMusic);
        findViewById(R.id.cardMusicOpen).setOnClickListener(openMusic);

        findViewById(R.id.btnPhoneRail).setOnClickListener(v ->
                safeStart(new Intent(Intent.ACTION_DIAL)));

        findViewById(R.id.btnAppsRail).setOnClickListener(v ->
                safeStart(new Intent(Settings.ACTION_APPLICATION_SETTINGS)));

        findViewById(R.id.btnPrev).setOnClickListener(v ->
                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        findViewById(R.id.btnPlay).setOnClickListener(v ->
                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        findViewById(R.id.btnNext).setOnClickListener(v ->
                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT));

        findViewById(R.id.btnSettings).setOnClickListener(v -> showSettingsDialog());

        findViewById(R.id.pillBattery).setOnClickListener(v -> {
            if (obdManager.isRunning()) {
                obdManager.disconnect();
                obdConnected = false;
                obdProvidingSpeed = false;
                tvStatusIcons.setText("● BT");
                tvStatusIcons.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
                tvVoltage.setText("OBD");
                tvVoltLbl.setText("TAP TO PAIR");
                handler.post(uiTick);
            } else {
                String savedAddr = prefs.getString(KEY_OBD_ADDR, "");
                if (savedAddr.isEmpty()) {
                    showObdDevicePicker();
                } else {
                    tvStatusIcons.setText("● OBD...");
                    obdManager.connect(savedAddr);
                }
            }
        });
    }

    private void launchPackageOrFallback(String pkg, Intent fallback) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        safeStart(launch != null ? launch : fallback);
    }

    private void safeStart(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "App not installed on this head unit", Toast.LENGTH_SHORT).show();
        }
    }

    private void openCarImagePicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        startActivityForResult(i, REQ_PICK_CAR);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_CAR && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                Bitmap bmp = BitmapFactory.decodeStream(is);
                if (bmp != null) {
                    File out = new File(getFilesDir(), CUSTOM_CAR_FILE);
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                    }
                    ivCarHero.setImageBitmap(bmp);
                    ivBootCar.setImageBitmap(bmp);
                    Toast.makeText(this, "Car image updated!", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "Could not load image", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showSettingsDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);

        EditText etName = new EditText(this);
        etName.setHint("Your name");
        etName.setText(prefs.getString(KEY_NAME, "Driver"));
        layout.addView(etName);

        EditText etPhrase = new EditText(this);
        etPhrase.setHint("Welcome phrase (e.g., Welcome aboard)");
        etPhrase.setText(prefs.getString(KEY_PHRASE, "Welcome aboard"));
        layout.addView(etPhrase);

        EditText etCarTitle = new EditText(this);
        etCarTitle.setHint("Car title (e.g., PRADO)");
        etCarTitle.setText(prefs.getString(KEY_CAR_TITLE, "PRADO"));
        layout.addView(etCarTitle);

        EditText etCarSub = new EditText(this);
        etCarSub.setHint("Car subtitle");
        etCarSub.setText(prefs.getString(KEY_CAR_SUB, "TOYOTA LAND CRUISER"));
        layout.addView(etCarSub);

        EditText etOutside = new EditText(this);
        etOutside.setHint("Outside temp (e.g., 22°C)");
        etOutside.setText(prefs.getString(KEY_OUTSIDE, "22°C"));
        layout.addView(etOutside);

        CheckBox cbChime = new CheckBox(this);
        cbChime.setText("Play welcome chime on boot");
        cbChime.setChecked(prefs.getBoolean(KEY_CHIME, true));
        layout.addView(cbChime);

        CheckBox cbTts = new CheckBox(this);
        cbTts.setText("Speak welcome greeting on boot");
        cbTts.setChecked(prefs.getBoolean(KEY_TTS, true));
        layout.addView(cbTts);

        new AlertDialog.Builder(this)
                .setTitle("Prado Cockpit Settings")
                .setView(layout)
                .setPositiveButton("Save", (d, w) -> {
                    prefs.edit()
                            .putString(KEY_NAME, etName.getText().toString().trim())
                            .putString(KEY_PHRASE, etPhrase.getText().toString().trim())
                            .putString(KEY_CAR_TITLE, etCarTitle.getText().toString().trim())
                            .putString(KEY_CAR_SUB, etCarSub.getText().toString().trim())
                            .putString(KEY_OUTSIDE, etOutside.getText().toString().trim())
                            .putBoolean(KEY_CHIME, cbChime.isChecked())
                            .putBoolean(KEY_TTS, cbTts.isChecked())
                            .apply();
                    applySavedLabels();
                })
                .setNeutralButton("Change Car Image", (d, w) -> openCarImagePicker())
                .setNegativeButton("Cancel", null)
                .show();
    }

    @SuppressLint("MissingPermission")
    private void showObdDevicePicker() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth not available on this unit", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                        != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions();
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            Toast.makeText(this, "Pair your ELM327 OBD adapter in Bluetooth Settings first",
                    Toast.LENGTH_LONG).show();
            return;
        }
        List<BluetoothDevice> list = new ArrayList<>(bonded);
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            BluetoothDevice d = list.get(i);
            labels[i] = (d.getName() != null ? d.getName() : "Unknown") + " (" + d.getAddress() + ")";
        }

        new AlertDialog.Builder(this)
                .setTitle("Select Paired ELM327 Adapter")
                .setItems(labels, (dialog, which) -> {
                    String addr = list.get(which).getAddress();
                    prefs.edit().putString(KEY_OBD_ADDR, addr).apply();
                    tvStatusIcons.setText("● OBD...");
                    obdManager.connect(addr);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void requestNeededPermissions() {
        List<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                    != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        }
        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_PERMS);
        } else {
            startGps();
        }
    }

    @SuppressLint("MissingPermission")
    private void startGps() {
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (locationManager != null) {
            try {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0f, this);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED) {
            startGps();
        }
    }

    @Override
    public void onLocationChanged(@NonNull Location location) {
        if (!obdProvidingSpeed && location.hasSpeed()) {
            int kmh = Math.round(location.getSpeed() * 3.6f);
            tvSpeedMini.setText("GPS Speed: " + kmh + " km/h");
        }
    }

    @Override
    public void onConnected(String deviceName) {
        runOnUiThread(() -> {
            obdConnected = true;
            tvStatusIcons.setText("● OBD");
            tvStatusIcons.setTextColor(ContextCompat.getColor(this, R.color.status_ok));
            tvStat1Lbl.setText("RPM");
            tvStat2Lbl.setText("COOLANT");
            tvVoltLbl.setText("BATTERY");
        });
    }

    @Override
    public void onDisconnected(String reason) {
        runOnUiThread(() -> {
            obdConnected = false;
            obdProvidingSpeed = false;
            tvStatusIcons.setText("● BT");
            tvStatusIcons.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            tvVoltage.setText("OBD");
            tvVoltLbl.setText("TAP TO PAIR");
            handler.post(uiTick);
        });
    }

    @Override
    public void onTelemetry(Integer rpm, Integer speedKmh, Integer coolantC,
                            Float batteryV, Integer throttlePct) {
        runOnUiThread(() -> {
            if (rpm != null) tvStat1Val.setText(String.valueOf(rpm));
            if (coolantC != null) tvStat2Val.setText(coolantC + "°C");
            if (batteryV != null) tvVoltage.setText(String.format(Locale.US, "%.1f V", batteryV));
            if (speedKmh != null) {
                obdProvidingSpeed = true;
                tvSpeedMini.setText("OBD Speed: " + speedKmh + " km/h");
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(uiTick);
        if (obdManager != null) obdManager.disconnect();
        if (locationManager != null) locationManager.removeUpdates(this);
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
    }
}
