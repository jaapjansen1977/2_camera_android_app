package nl.motion.twocam;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity {
    private static final UUID SERVICE = UUID.fromString("6d03658b-5bbe-44c5-91b7-bb09d19a9e25");
    private Button lead, guest, prepare, start, stop;
    private TextView status;
    private Capture capture;
    private volatile BluetoothSocket socket;
    private volatile BluetoothServerSocket listener;
    private DataOutputStream output;
    private boolean controller, connected;
    private String session;
    private long offset, bestRtt;
    private int pings;
    private int remoteFps;
    private boolean remoteReady, localReady, remoteSaved, localSaved, recording;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24,16,24,16);
        root.setFitsSystemWindows(true);
        TextView title = new TextView(this);
        title.setText("Twee camera’s");
        title.setTextSize(25);
        root.addView(title);
        status = new TextView(this);
        root.addView(status);
        status.setText("Koppel beide telefoons eerst in de Android Bluetooth-instellingen.");
        LinearLayout controls = new LinearLayout(this);
        HorizontalScrollView toolbar = new HorizontalScrollView(this);
        toolbar.addView(controls);
        root.addView(toolbar);
        button(controls,"Bluetooth-instellingen", () -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        lead = button(controls,"Bediening", () -> choose(true));
        guest = button(controls,"Tweede camera", () -> choose(false));
        prepare = button(controls,"Voorbereiden", this::preparePair);
        start = button(controls,"Opnemen", () -> schedulePair("START"));
        stop = button(controls,"Stop", () -> schedulePair("STOP"));
        TextureView preview = new TextureView(this);
        root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        capture = new Capture(this, preview);
        setContentView(root);
        buttons();
    }

    private Button button(LinearLayout row, String name, Runnable action) {
        Button button = new Button(this);
        button.setText(name);
        button.setAllCaps(false);
        row.addView(button);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void buttons() {
        lead.setEnabled(!connected && socket == null && listener == null);
        guest.setEnabled(lead.isEnabled());
        prepare.setEnabled(controller && connected && session == null && pings == 8);
        start.setEnabled(controller && connected && localReady && remoteReady && !recording);
        stop.setEnabled(controller && connected && recording);
    }

    private void choose(boolean leader) {
        ArrayList<String> permissions = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.CAMERA);
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (!permissions.isEmpty()) {
            requestPermissions(permissions.toArray(new String[0]), 1);
            status.setText("Geef toestemming en kies daarna opnieuw je rol.");
            return;
        }
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) { status.setText("Zet Bluetooth aan."); return; }
        controller = leader;
        if (leader) {
            List<BluetoothDevice> devices = new ArrayList<>(adapter.getBondedDevices());
            if (devices.isEmpty()) { status.setText("Koppel de telefoons eerst in Bluetooth-instellingen."); return; }
            String[] labels = devices.stream().map(d -> d.getName()+" · "+d.getAddress()).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Kies de tweede telefoon")
                .setItems(labels,(dialog,index) -> connect(adapter,devices.get(index))).show();
        } else connect(adapter,null);
    }

    private void connect(BluetoothAdapter adapter, BluetoothDevice device) {
        lead.setEnabled(false); guest.setEnabled(false);
        status.setText(device == null ? "Wacht op de bediening…" : "Verbinding maken…");
        new Thread(() -> {
            try {
                if (device == null) {
                    listener = adapter.listenUsingRfcommWithServiceRecord("Twee Cameras",SERVICE);
                    socket = listener.accept();
                    listener.close(); listener = null;
                } else {
                    socket = device.createRfcommSocketToServiceRecord(SERVICE);
                    socket.connect();
                }
                DataOutputStream stream = new DataOutputStream(socket.getOutputStream());
                DataInputStream input = new DataInputStream(socket.getInputStream());
                runOnUiThread(() -> {
                    output = stream; connected = true; pings = 0; bestRtt = Long.MAX_VALUE;
                    status.setText(controller ? "Verbonden. Klokken vergelijken…" : "Verbonden. Wacht op de bediening.");
                    if (controller) ping();
                    buttons();
                });
                while (true) {
                    String message = input.readUTF();
                    long received = now();
                    runOnUiThread(() -> receive(message,received));
                }
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> disconnect("Verbinding beëindigd: "+error.getMessage()));
            }
        },"bluetooth").start();
    }

    private static long now() { return SystemClock.elapsedRealtimeNanos(); }
    private boolean send(String text) {
        try {
            if (output == null) return false;
            output.writeUTF(text); output.flush(); return true;
        } catch (IOException error) { disconnect("Bluetooth-bericht mislukt."); return false; }
    }
    private void ping() { send("PING "+now()); }

    private void receive(String message,long time) {
        String[] parts = message.split(" ");
        try {
            switch (parts[0]) {
                case "PING": if (!controller) send("PONG "+parts[1]+" "+time+" "+now()); break;
                case "PONG":
                    if (!controller || pings >= 8) break;
                    long sent=Long.parseLong(parts[1]), remoteIn=Long.parseLong(parts[2]), remoteOut=Long.parseLong(parts[3]);
                    long rtt=(time-sent)-(remoteOut-remoteIn);
                    if (rtt>=0 && rtt<bestRtt) {
                        bestRtt=rtt;
                        offset=((remoteIn-sent)+(remoteOut-time))/2;
                    }
                    if (++pings<8) ping();
                    else if (bestRtt==Long.MAX_VALUE) disconnect("Klokmeting mislukt.");
                    else status.setText(String.format(Locale.ROOT,"Verbonden · snelste klokmeting %.1f ms",bestRtt/1e6));
                    break;
                case "PREP":
                    if (controller || session!=null) break;
                    session=UUID.fromString(parts[1]).toString();
                    prepareLocal();
                    break;
                case "READY":
                    if (controller && Objects.equals(session,parts[1])) {
                        remoteFps=Integer.parseInt(parts[2]); remoteReady=true; readyStatus();
                    }
                    break;
                case "START": case "STOP":
                    if (!controller && Objects.equals(session,parts[1]))
                        schedule(parts[0],Long.parseLong(parts[2]),Long.parseLong(parts[3]),Long.parseLong(parts[4]));
                    break;
                case "SAVED":
                    if (controller && Objects.equals(session,parts[1])) { remoteSaved=true; savedStatus(); }
                    break;
                case "ERROR": disconnect("De andere telefoon meldt een opnamefout."); break;
                default: break;
            }
        } catch (RuntimeException error) { disconnect("Ongeldig opnamebericht."); }
        buttons();
    }

    private void preparePair() {
        session=UUID.randomUUID().toString();
        if (send("PREP "+session)) prepareLocal();
    }
    private void prepareLocal() {
        status.setText("Camera voorbereiden…");
        capture.prepare(session,controller ? "A" : "B",() -> {
            localReady=true;
            if (!controller) send("READY "+session+" "+capture.fps());
            readyStatus(); buttons();
        },this::captureError);
    }
    private void readyStatus() {
        if (controller && localReady && remoteReady)
            status.setText("Beide cameras klaar · A "+capture.fps()+" fps / B "+remoteFps+" fps");
        if (!controller && localReady) status.setText("Camera klaar. Wacht op Opnemen.");
    }
    private void schedulePair(String action) {
        long target=now()+1_200_000_000L;
        if (send(action+" "+session+" "+(target+offset)+" "+offset+" "+bestRtt))
            schedule(action,target,offset,bestRtt);
    }
    private void schedule(String action,long target,long delta,long rtt) {
        if ("START".equals(action)) {
            if (!localReady || recording) return;
            recording=true;
            status.setText("Opname start over ongeveer één seconde.");
            capture.scheduleStart(target,delta,rtt,() -> status.setText("Opnemen…"),this::captureError);
        } else {
            if (!recording) return;
            recording=false; localReady=false; remoteReady=false;
            status.setText("Opname afronden…");
            capture.scheduleStop(target,() -> {
                localSaved=true;
                if (!controller) send("SAVED "+session);
                savedStatus();
            },this::captureError);
        }
        buttons();
    }
    private void savedStatus() {
        if (!localSaved || (controller && !remoteSaved)) return;
        status.setText("Opgeslagen in Movies/TweeCameras op elk toestel. Opname-ID: "+session);
        session=null; localSaved=false; remoteSaved=false;
        buttons();
    }
    private void captureError(String message) {
        send("ERROR");
        disconnect(message);
    }
    private void disconnect(String message) {
        connected=false; output=null;
        try { if(socket!=null) socket.close(); } catch(IOException ignored) {}
        try { if(listener!=null) listener.close(); } catch(IOException ignored) {}
        socket=null; listener=null;
        session=null; recording=false; localReady=false; remoteReady=false; localSaved=false; remoteSaved=false;
        capture.abort();
        status.setText(message);
        buttons();
    }
    @Override protected void onStop() {
        super.onStop();
        if (socket != null || listener != null) disconnect("Sessie beëindigd. Houd beide apps open tijdens de meting.");
    }
    @Override protected void onDestroy() { capture.close(); super.onDestroy(); }
}
