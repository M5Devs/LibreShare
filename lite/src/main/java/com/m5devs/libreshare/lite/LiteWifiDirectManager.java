package com.m5devs.libreshare.lite;

import android.annotation.TargetApi;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.NetworkInfo;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Wi-Fi Direct group-owner helper. createGroup() makes this phone the group
 * owner so Android and non-Android browsers can join with SSID + passphrase.
 */
public final class LiteWifiDirectManager {

    public interface Listener {
        void onIdle();

        void onStarting();

        void onActive(String ssid, String passphrase, String hostIp);

        void onError(String message);
    }

    private final Context context;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WifiP2pManager manager;
    private WifiP2pManager.Channel channel;
    private BroadcastReceiver receiver;
    private boolean receiverRegistered;
    private volatile boolean active;

    public LiteWifiDirectManager(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        try {
            manager = (WifiP2pManager) this.context.getSystemService(Context.WIFI_P2P_SERVICE);
            if (manager != null) {
                channel = manager.initialize(this.context, this.context.getMainLooper(),
                    new WifiP2pManager.ChannelListener() {
                        @Override
                        public void onChannelDisconnected() {
                            active = false;
                            LiteWifiDirectManager.this.listener.onError("Wi-Fi Direct channel disconnected");
                        }
                    });
            }
        } catch (RuntimeException e) {
            manager = null;
            channel = null;
            this.listener.onError("Wi-Fi Direct is not available");
        }
    }

    public boolean isActive() {
        return active;
    }

    public boolean isSupported() {
        return manager != null && channel != null;
    }

    public void startGroup() {
        if (!isSupported()) {
            listener.onError("Wi-Fi Direct is not available on this device");
            return;
        }
        listener.onStarting();
        try {
            registerReceiver();
            manager.createGroup(channel, new WifiP2pManager.ActionListener() {
                @Override
                public void onSuccess() {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            requestInfo();
                        }
                    });
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            requestInfo();
                        }
                    }, 1000L);
                }

                @Override
                public void onFailure(int reason) {
                    active = false;
                    unregisterReceiver();
                    listener.onError(actionFailure(reason));
                }
            });
        } catch (SecurityException e) {
            listener.onError("Wi-Fi Direct permission was denied");
        } catch (RuntimeException e) {
            listener.onError("Could not create Wi-Fi Direct group");
        }
    }

    public void stopGroup() {
        try {
            if (isSupported()) {
                manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
                    @Override
                    public void onSuccess() {
                        idle();
                    }

                    @Override
                    public void onFailure(int reason) {
                        idle();
                    }
                });
            } else {
                idle();
            }
        } catch (SecurityException e) {
            idle();
        } catch (RuntimeException e) {
            idle();
        }
    }

    public void release() {
        try {
            if (isSupported()) {
                manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
                    @Override
                    public void onSuccess() {
                    }

                    @Override
                    public void onFailure(int reason) {
                    }
                });
            }
        } catch (Exception ignored) {
        }
        unregisterReceiver();
        if (channel != null && Build.VERSION.SDK_INT >= 27) {
            closeChannel(channel);
        }
        channel = null;
        manager = null;
        active = false;
    }

    private void requestInfo() {
        if (!isSupported()) {
            return;
        }
        try {
            manager.requestGroupInfo(channel, new WifiP2pManager.GroupInfoListener() {
                @Override
                public void onGroupInfoAvailable(WifiP2pGroup group) {
                    if (group == null || group.getNetworkName() == null
                        || group.getNetworkName().length() == 0) {
                        return;
                    }
                    final String ssid = group.getNetworkName();
                    final String passphrase = group.getPassphrase() == null ? "" : group.getPassphrase();
                    manager.requestConnectionInfo(channel, new WifiP2pManager.ConnectionInfoListener() {
                        @Override
                        public void onConnectionInfoAvailable(WifiP2pInfo info) {
                            String host = "192.168.49.1";
                            if (info != null && info.groupOwnerAddress != null) {
                                String candidate = info.groupOwnerAddress.getHostAddress();
                                if (candidate != null && candidate.length() > 0) {
                                    host = candidate;
                                }
                            }
                            active = true;
                            listener.onActive(ssid, passphrase, host);
                        }
                    });
                }
            });
        } catch (SecurityException e) {
            listener.onError("Wi-Fi Direct permission was denied");
        } catch (RuntimeException e) {
            listener.onError("Could not read Wi-Fi Direct group information");
        }
    }

    private void idle() {
        active = false;
        unregisterReceiver();
        listener.onIdle();
    }

    private void registerReceiver() {
        if (receiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(action)) {
                    int state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED);
                    if (state == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                        active = false;
                        listener.onError("Wi-Fi is disabled");
                    }
                } else if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
                    NetworkInfo networkInfo = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
                    if (networkInfo == null || networkInfo.isConnected()) {
                        requestInfo();
                    }
                }
            }
        };
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver33(context, receiver, filter);
        } else {
            context.registerReceiver(receiver, filter);
        }
        receiverRegistered = true;
    }

    @TargetApi(33)
    private void registerReceiver33(Context context, BroadcastReceiver receiver, IntentFilter filter) {
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
    }

    private void unregisterReceiver() {
        if (receiverRegistered && receiver != null) {
            try {
                context.unregisterReceiver(receiver);
            } catch (RuntimeException ignored) {
            }
        }
        receiverRegistered = false;
        receiver = null;
    }

    @TargetApi(27)
    private static void closeChannel(WifiP2pManager.Channel channel) {
        try {
            channel.close();
        } catch (Exception ignored) {
        }
    }

    private static String actionFailure(int reason) {
        if (reason == WifiP2pManager.P2P_UNSUPPORTED) {
            return "Wi-Fi Direct is not supported";
        }
        if (reason == WifiP2pManager.BUSY) {
            return "Wi-Fi Direct is busy; turn Wi-Fi off and on, then retry";
        }
        return "Could not create Wi-Fi Direct group (reason " + reason + ")";
    }
}
