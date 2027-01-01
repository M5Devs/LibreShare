package com.m5devs.libreshare.lite;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Classic View-based activity for LibreShare Lite (API 14+). */
public final class MainActivity extends Activity {

    private static final int REQUEST_PERMISSIONS = 41;
    private static final int REQUEST_PICK_FILE = 42;
    private static final int REQUEST_STORAGE_PERMISSION = 43;

    private TextView statusView;
    private TextView ssidView;
    private TextView passphraseView;
    private TextView urlView;
    private TextView pinView;
    private Button shareButton;
    private Button pickButton;
    private CheckBox openAccessView;
    private ListView fileListView;
    private ArrayAdapter<LiteFile> fileAdapter;

    private LiteFileStore store;
    private LiteAuth auth;
    private LiteWebServer server;
    private LiteWifiDirectManager wifi;
    private PowerManager.WakeLock wakeLock;
    private boolean starting;
    private boolean sharing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusView = (TextView) findViewById(R.id.status);
        ssidView = (TextView) findViewById(R.id.ssid);
        passphraseView = (TextView) findViewById(R.id.passphrase);
        urlView = (TextView) findViewById(R.id.server_url);
        pinView = (TextView) findViewById(R.id.pin);
        shareButton = (Button) findViewById(R.id.share_button);
        pickButton = (Button) findViewById(R.id.pick_file);
        openAccessView = (CheckBox) findViewById(R.id.open_access);
        fileListView = (ListView) findViewById(R.id.file_list);

        store = new LiteFileStore(this);
        auth = new LiteAuth(false, LiteAuth.randomPin());
        server = new LiteWebServer(store, 8080, new LiteAndroidAssets(this),
            new LiteStorage(this), auth, "LibreShare Lite");
        fileAdapter = new ArrayAdapter<LiteFile>(this, android.R.layout.simple_list_item_1,
            new ArrayList<LiteFile>());
        fileListView.setAdapter(fileAdapter);
        store.setListener(new LiteFileStore.Listener() {
            @Override
            public void onFilesChanged() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshFiles();
                    }
                });
            }
        });
        store.setExportHandler(new LiteFileStore.ExportHandler() {
            @Override
            public void onCompleted(final LiteFile file) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        LiteDownloadsExporter.export(getApplicationContext(), file);
                    }
                }, "Lite-export").start();
            }
        });

        wifi = new LiteWifiDirectManager(this, new LiteWifiDirectManager.Listener() {
            @Override
            public void onIdle() {
                stopSharingUi();
            }

            @Override
            public void onStarting() {
                starting = true;
                statusView.setText("Starting Wi-Fi Direct…");
                shareButton.setText(R.string.stop_sharing);
            }

            @Override
            public void onActive(String ssid, String passphrase, String hostIp) {
                starting = false;
                sharing = true;
                statusView.setText("Sharing");
                shareButton.setText(R.string.stop_sharing);
                ssidView.setText(ssid);
                passphraseView.setText(passphrase.length() == 0 ? "(open network)" : passphrase);
                if (!server.start()) {
                    sharing = false;
                    shareButton.setText(R.string.start_sharing);
                    releaseWakeLock();
                    statusView.setText("Could not start web server on port 8080");
                    wifi.stopGroup();
                    return;
                }
                urlView.setText("http://" + hostIp + ":" + server.getPort());
                acquireWakeLock();
                refreshFiles();
            }

            @Override
            public void onError(String message) {
                starting = false;
                sharing = false;
                server.stop();
                releaseWakeLock();
                statusView.setText("Error: " + message);
                shareButton.setText(R.string.start_sharing);
                ssidView.setText("-");
                passphraseView.setText("-");
                urlView.setText("-");
            }
        });

        shareButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (sharing || starting) {
                    stopSharing();
                } else {
                    startSharing();
                }
            }
        });
        pickButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("*/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(Intent.createChooser(intent, "Pick a file"), REQUEST_PICK_FILE);
            }
        });
        openAccessView.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                auth.setOpen(isChecked);
                updatePinDisplay();
            }
        });
        findViewById(R.id.copy_ssid).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                copyText(ssidView.getText().toString());
            }
        });
        findViewById(R.id.copy_passphrase).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                copyText(passphraseView.getText().toString());
            }
        });
        findViewById(R.id.copy_url).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                copyText(urlView.getText().toString());
            }
        });

        updatePinDisplay();
        refreshFiles();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshFiles();
    }

    @Override
    protected void onDestroy() {
        if (wifi != null) {
            wifi.release();
        }
        if (server != null) {
            server.stop();
        }
        releaseWakeLock();
        super.onDestroy();
    }

    private void startSharing() {
        if (wifi == null || !wifi.isSupported()) {
            statusView.setText(R.string.wifi_direct_unavailable);
            return;
        }
        String[] permissions = requiredPermissions();
        if (permissions.length > 0 && Build.VERSION.SDK_INT >= 23 && !hasPermissions(permissions)) {
            starting = true;
            statusView.setText(R.string.permission_needed);
            requestPermissions(permissions, REQUEST_PERMISSIONS);
            return;
        }
        starting = true;
        requestOptionalStoragePermission();
        wifi.startGroup();
    }

    private void requestOptionalStoragePermission() {
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
            && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                REQUEST_STORAGE_PERMISSION);
        }
    }

    private void stopSharing() {
        starting = false;
        sharing = false;
        if (wifi != null) {
            wifi.stopGroup();
        } else {
            stopSharingUi();
        }
    }

    private void stopSharingUi() {
        starting = false;
        sharing = false;
        if (server != null) {
            server.stop();
        }
        releaseWakeLock();
        statusView.setText(R.string.status_idle);
        shareButton.setText(R.string.start_sharing);
        ssidView.setText("-");
        passphraseView.setText("-");
        urlView.setText("-");
    }

    private String[] requiredPermissions() {
        if (Build.VERSION.SDK_INT < 23) {
            return new String[0];
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return new String[]{"android.permission.NEARBY_WIFI_DEVICES"};
        }
        return new String[]{
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        };
    }

    private boolean hasPermissions(String[] permissions) {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        for (String permission : permissions) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS) {
            return;
        }
        boolean granted = grantResults.length > 0;
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                granted = false;
                break;
            }
        }
        if (granted) {
            starting = true;
            wifi.startGroup();
        } else {
            starting = false;
            statusView.setText(R.string.permission_needed);
            shareButton.setText(R.string.start_sharing);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_FILE || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        InputStream input = null;
        try {
            String name = displayName(uri);
            String type = getContentResolver().getType(uri);
            input = getContentResolver().openInputStream(uri);
            if (input == null) {
                Toast.makeText(this, "Could not open file", Toast.LENGTH_SHORT).show();
                return;
            }
            LiteFile file = store.addFromStream(name, type, input);
            if (file == null) {
                Toast.makeText(this, "Could not copy file", Toast.LENGTH_SHORT).show();
            } else {
                refreshFiles();
                Toast.makeText(this, "Shared " + file.getName(), Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Could not copy file", Toast.LENGTH_SHORT).show();
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String displayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && name.length() > 0) {
                    return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        String fallback = uri.getLastPathSegment();
        return fallback == null || fallback.length() == 0 ? "picked_file" : fallback;
    }

    private void refreshFiles() {
        if (fileAdapter == null || store == null) {
            return;
        }
        List<LiteFile> files = store.list();
        fileAdapter.clear();
        for (LiteFile file : files) {
            fileAdapter.add(file);
        }
        fileAdapter.notifyDataSetChanged();
    }

    private void updatePinDisplay() {
        if (auth.isOpen()) {
            pinView.setText("Open access — no PIN required");
        } else {
            pinView.setText(auth.getPin());
        }
    }

    private void copyText(String text) {
        if (text == null || text.length() == 0 || "-".equals(text)) {
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("LibreShare", text));
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (power != null) {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LibreShareLite:share");
                wakeLock.setReferenceCounted(false);
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire();
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }
}
