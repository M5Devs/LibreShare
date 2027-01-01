package com.m5devs.libreshare.lite;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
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
    private static final int REQUEST_NOTIFICATION_PERMISSION = 44;

    private TextView statusView;
    private TextView ssidView;
    private TextView passphraseView;
    private TextView urlView;
    private TextView pinView;
    private TextView transferStatusView;
    private TextView messageHistoryView;
    private View sessionRow;
    private TextView sessionCountView;
    private Button disconnectAllButton;
    private EditText messageInputView;
    private Button shareButton;
    private Button pickButton;
    private CheckBox openAccessView;
    private ListView fileListView;
    private ArrayAdapter<LiteFile> fileAdapter;

    private LiteFileStore store;
    private LiteAuth auth;
    private LiteWebServer server;
    private LiteWifiDirectManager wifi;
    private boolean starting;
    private boolean sharing;
    private final Handler uiHandler = new Handler();
    private final Runnable sessionTicker = new Runnable() {
        @Override
        public void run() {
            refreshSessionStatus();
            uiHandler.postDelayed(this, 2000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusView = (TextView) findViewById(R.id.status);
        ssidView = (TextView) findViewById(R.id.ssid);
        passphraseView = (TextView) findViewById(R.id.passphrase);
        urlView = (TextView) findViewById(R.id.server_url);
        pinView = (TextView) findViewById(R.id.pin);
        transferStatusView = (TextView) findViewById(R.id.transfer_status);
        messageHistoryView = (TextView) findViewById(R.id.message_history);
        sessionRow = findViewById(R.id.session_row);
        sessionCountView = (TextView) findViewById(R.id.session_count);
        disconnectAllButton = (Button) findViewById(R.id.disconnect_all);
        messageInputView = (EditText) findViewById(R.id.message_input);
        shareButton = (Button) findViewById(R.id.share_button);
        pickButton = (Button) findViewById(R.id.pick_file);
        openAccessView = (CheckBox) findViewById(R.id.open_access);
        fileListView = (ListView) findViewById(R.id.file_list);

        store = new LiteFileStore(this);
        auth = new LiteAuth(false, LiteAuth.randomPin());
        server = new LiteWebServer(store, 8080, new LiteAndroidAssets(this),
            new LiteStorage(this), auth, "LibreShare Lite");
        server.getTransferTracker().setListener(new LiteTransferTracker.Listener() {
            @Override
            public void onTransfersChanged() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshTransferStatus();
                    }
                });
            }
        });
        store.setTextListener(new LiteFileStore.TextListener() {
            @Override
            public void onTextChanged() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshMessages();
                    }
                });
            }
        });
        findViewById(R.id.send_message).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String text = messageInputView.getText().toString();
                if (store.setSharedText(text, LiteTextMessage.Source.APP) != null) {
                    messageInputView.setText("");
                    refreshMessages();
                }
            }
        });
        fileAdapter = new ArrayAdapter<LiteFile>(this, android.R.layout.simple_list_item_1,
            new ArrayList<LiteFile>());
        fileListView.setAdapter(fileAdapter);
        fileListView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                LiteFile file = fileAdapter.getItem(position);
                if (file != null && !LiteFileOpener.open(MainActivity.this, file)) {
                    Toast.makeText(MainActivity.this, R.string.open_failed, Toast.LENGTH_LONG).show();
                }
            }
        });
        fileListView.setOnItemLongClickListener(
            new android.widget.AdapterView.OnItemLongClickListener() {
                @Override
                public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view,
                                               int position, long id) {
                    LiteFile file = fileAdapter.getItem(position);
                    if (file != null) {
                        confirmDelete(file);
                    }
                    return true;
                }
            });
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
                    LiteShareService.stop(MainActivity.this);
                    statusView.setText("Could not start web server on port 8080");
                    wifi.stopGroup();
                    return;
                }
                urlView.setText("http://" + hostIp + ":" + server.getPort());
                LiteShareService.start(MainActivity.this);
                refreshFiles();
            }

            @Override
            public void onError(String message) {
                starting = false;
                sharing = false;
                server.stop();
                LiteShareService.stop(MainActivity.this);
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

        disconnectAllButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                auth.revokeAllSessions();
                refreshSessionStatus();
                Toast.makeText(MainActivity.this, R.string.all_sessions_disconnected,
                    Toast.LENGTH_SHORT).show();
            }
        });

        updatePinDisplay();
        refreshFiles();
        refreshTransferStatus();
        refreshMessages();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshFiles();
        refreshSessionStatus();
        uiHandler.removeCallbacks(sessionTicker);
        uiHandler.postDelayed(sessionTicker, 2000L);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(sessionTicker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(sessionTicker);
        if (wifi != null) {
            wifi.release();
        }
        if (server != null) {
            server.stop();
        }
        LiteShareService.stop(MainActivity.this);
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
        requestOptionalNotificationPermission();
        requestOptionalStoragePermission();
        wifi.startGroup();
    }

    private void requestOptionalNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},
                REQUEST_NOTIFICATION_PERMISSION);
        }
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
        LiteShareService.stop(MainActivity.this);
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

    private void refreshTransferStatus() {
        if (transferStatusView == null || server == null) {
            return;
        }
        List<LiteTransferTracker.Transfer> transfers = server.getTransferTracker().snapshot();
        if (transfers.isEmpty()) {
            transferStatusView.setText(R.string.no_transfers);
            return;
        }
        LiteTransferTracker.Transfer transfer = transfers.get(transfers.size() - 1);
        if (transfer.status == LiteTransferTracker.Status.COMPLETED) {
            transferStatusView.setText(getString(R.string.transfer_done, transfer.fileName));
            return;
        }
        if (transfer.status == LiteTransferTracker.Status.FAILED) {
            transferStatusView.setText(getString(R.string.transfer_error, transfer.fileName));
            return;
        }
        String direction = getString(transfer.direction == LiteTransferTracker.Direction.INCOMING
            ? R.string.incoming : R.string.outgoing);
        String text = getString(
            R.string.transfer_status,
            direction + " " + transfer.fileName,
            Math.round(transfer.getFraction() * 100),
            LiteFormat.bytes(transfer.bytesTransferred),
            LiteFormat.bytes(transfer.totalBytes),
            LiteFormat.bytes(transfer.speedBytesPerSec)
        );
        if (transfer.etaSeconds > 0L) {
            text += getString(R.string.transfer_eta, formatDuration(transfer.etaSeconds));
        }
        transferStatusView.setText(text);
    }

    private void refreshMessages() {
        if (messageHistoryView == null || store == null) {
            return;
        }
        List<LiteTextMessage> messages = store.getTextHistory();
        StringBuilder text = new StringBuilder();
        int start = Math.max(0, messages.size() - 12);
        for (int i = messages.size() - 1; i >= start; i--) {
            LiteTextMessage message = messages.get(i);
            String source = getString(message.source == LiteTextMessage.Source.APP
                ? R.string.message_source_app : R.string.message_source_browser);
            text.append(source).append(": ").append(message.text).append('\n');
        }
        messageHistoryView.setText(text.toString().trim());
    }

    private void confirmDelete(final LiteFile file) {
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_file, file.getName()))
            .setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (store.remove(file.getId())) {
                        refreshFiles();
                        Toast.makeText(MainActivity.this,
                            getString(R.string.file_deleted, file.getName()),
                            Toast.LENGTH_SHORT).show();
                    }
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    private static String formatDuration(long seconds) {
        if (seconds <= 0L) {
            return "0s";
        }
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        if (hours > 0L) {
            return String.format(java.util.Locale.US, "%dh %02dm", hours, minutes);
        }
        if (minutes > 0L) {
            return String.format(java.util.Locale.US, "%dm %02ds", minutes, secs);
        }
        return secs + "s";
    }

    private void updatePinDisplay() {
        if (auth.isOpen()) {
            pinView.setText("Open access — no PIN required");
        } else {
            pinView.setText(auth.getPin());
        }
        refreshSessionStatus();
    }

    private void refreshSessionStatus() {
        if (sessionRow == null || sessionCountView == null || disconnectAllButton == null
            || auth == null) {
            return;
        }
        if (auth.isOpen()) {
            sessionRow.setVisibility(View.GONE);
            return;
        }
        sessionRow.setVisibility(View.VISIBLE);
        int count = auth.activeSessionCount();
        sessionCountView.setText(getString(R.string.active_sessions, count));
        disconnectAllButton.setEnabled(count > 0);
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



}
