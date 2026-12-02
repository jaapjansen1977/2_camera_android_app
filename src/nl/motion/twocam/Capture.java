package nl.motion.twocam;

import android.content.ContentValues;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Size;
import android.view.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

final class Capture {
    private final MainActivity activity;
    private final TextureView preview;
    private final HandlerThread thread = new HandlerThread("camera");
    private final Handler worker;
    private CameraDevice device;
    private CameraCaptureSession camera;
    private MediaRecorder recorder;
    private Surface surface;
    private File video;
    private String name;
    private volatile int fps;
    private boolean realtime, active;
    private int generation;
    private long scheduledStart, started, offset, roundTrip;
    private final ArrayList<Long> timestamps = new ArrayList<>();

    Capture(MainActivity activity, TextureView preview) {
        this.activity=activity; this.preview=preview;
        thread.start(); worker=new Handler(thread.getLooper());
    }
    int fps() { return fps; }
    private static long now() { return SystemClock.elapsedRealtimeNanos(); }

    void prepare(String id,String role,Runnable ready,Consumer<String> failed) {
        SurfaceTexture texture=preview.getSurfaceTexture();
        worker.post(() -> {
            release();
            int attempt=generation;
            try {
                if (texture==null) throw new IOException("Het camerabeeld is nog niet klaar.");
                CameraManager manager=activity.getSystemService(CameraManager.class);
                String selected=null;
                for (String idCandidate:manager.getCameraIdList()) {
                    if (Objects.equals(manager.getCameraCharacteristics(idCandidate).get(CameraCharacteristics.LENS_FACING),
                                       CameraCharacteristics.LENS_FACING_BACK)) { selected=idCandidate; break; }
                }
                if (selected==null) throw new IOException("Geen achtercamera gevonden.");
                CameraCharacteristics info=manager.getCameraCharacteristics(selected);
                realtime=Objects.equals(info.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE),
                                        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME);
                StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                Size size=Arrays.stream(map.getOutputSizes(MediaRecorder.class))
                    .filter(s -> s.getWidth()<=1920 && s.getHeight()<=1080)
                    .min(Comparator.comparingLong(s -> Math.abs((long)s.getWidth()*s.getHeight()-1280L*720)))
                    .orElseThrow(() -> new IOException("Geen ondersteund videoformaat gevonden."));
                Range<Integer>[] ranges=info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                Range<Integer> rate=Arrays.stream(ranges).filter(r -> r.getUpper()==30)
                    .max(Comparator.comparingInt(r -> r.getLower()))
                    .orElseThrow(() -> new IOException("Geen cameramodus met doelwaarde 30 fps."));
                fps=rate.getUpper();
                name=id+"_"+role;
                video=new File(activity.getCacheDir(),name+".mp4");
                recorder=Build.VERSION.SDK_INT>=31 ? new MediaRecorder(activity) : new MediaRecorder();
                recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
                recorder.setVideoSize(size.getWidth(),size.getHeight());
                recorder.setVideoFrameRate(fps);
                recorder.setVideoEncodingBitRate(5_000_000);
                recorder.setOutputFile(video.getAbsolutePath());
                recorder.prepare();
                texture.setDefaultBufferSize(size.getWidth(),size.getHeight());
                surface=new Surface(texture);
                manager.openCamera(selected,new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice opened) {
                        if (attempt!=generation) { opened.close(); return; }
                        device=opened;
                        try {
                            Surface encoder=recorder.getSurface();
                            opened.createCaptureSession(Arrays.asList(surface,encoder),new CameraCaptureSession.StateCallback() {
                                @Override public void onConfigured(CameraCaptureSession configured) {
                                    if (attempt!=generation) { configured.close(); return; }
                                    camera=configured;
                                    try {
                                        CaptureRequest.Builder request=device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                                        request.addTarget(surface); request.addTarget(encoder);
                                        request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,rate);
                                        configured.setRepeatingRequest(request.build(),new CameraCaptureSession.CaptureCallback() {
                                            @Override public void onCaptureCompleted(CameraCaptureSession session,CaptureRequest req,TotalCaptureResult result) {
                                                Long timestamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
                                                if (active && timestamp!=null) timestamps.add(timestamp);
                                            }
                                        },worker);
                                        activity.runOnUiThread(ready);
                                    } catch(Exception error) { fail(failed,error); }
                                }
                                @Override public void onConfigureFailed(CameraCaptureSession session) {
                                    if (attempt==generation) fail(failed,new IOException("Camera kan video en preview niet tegelijk openen."));
                                }
                            },worker);
                        } catch(Exception error) { fail(failed,error); }
                    }
                    @Override public void onDisconnected(CameraDevice cameraDevice) {
                        cameraDevice.close();
                        if (attempt==generation) fail(failed,new IOException("Camera losgekoppeld."));
                    }
                    @Override public void onError(CameraDevice cameraDevice,int error) {
                        cameraDevice.close();
                        if (attempt==generation) fail(failed,new IOException("Camerafout "+error));
                    }
                },worker);
            } catch(Exception error) { fail(failed,error); }
        });
    }

    private void at(long target,Runnable task) {
        worker.post(() -> {
            int attempt=generation;
            worker.postDelayed(() -> { if(attempt==generation) task.run(); },
                               Math.max(0,(target-now())/1_000_000L));
        });
    }

    void scheduleStart(long target,long clockOffset,long rtt,Runnable launched,Consumer<String> failed) {
        at(target,() -> {
            try {
                if (recorder==null) throw new IOException("Camera is niet voorbereid.");
                scheduledStart=target; offset=clockOffset; roundTrip=rtt;
                started=now();
                recorder.start(); active=true;
                activity.runOnUiThread(launched);
            } catch(Exception error) { fail(failed,error); }
        });
    }

    void scheduleStop(long target,Runnable saved,Consumer<String> failed) {
        at(target,() -> {
            try {
                save(target,false);
                activity.runOnUiThread(saved);
            } catch(Exception error) { fail(failed,error); }
            finally { release(); }
        });
    }

    private void save(long target,boolean interrupted) throws Exception {
        if (!active) throw new IOException("Er loopt geen opname.");
        long stopped=now();
        active=false; recorder.stop();
        JSONObject meta=new JSONObject();
        meta.put("file",name+".mp4");
        meta.put("target_fps",fps);
        meta.put("scheduled_start_local_ns",scheduledStart);
        meta.put("start_call_local_ns",started);
        meta.put("scheduled_stop_local_ns",target);
        meta.put("stop_call_local_ns",stopped);
        meta.put("second_minus_controller_clock_ns",offset);
        meta.put("clock_round_trip_ns",roundTrip);
        meta.put("sensor_clock_is_realtime",realtime);
        meta.put("interrupted",interrupted);
        meta.put("capture_result_timestamps_ns",new JSONArray(timestamps));
        File timing=new File(activity.getCacheDir(),name+".json");
        try (FileOutputStream stream=new FileOutputStream(timing)) {
            stream.write(meta.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        publish(video,"video/mp4",MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY));
        publish(timing,"application/json",MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY));
        video.delete(); timing.delete();
    }

    private void publish(File file,String mime,Uri collection) throws IOException {
        ContentValues entry=new ContentValues();
        entry.put(MediaStore.MediaColumns.DISPLAY_NAME,file.getName());
        entry.put(MediaStore.MediaColumns.MIME_TYPE,mime);
        entry.put(MediaStore.MediaColumns.RELATIVE_PATH,mime.startsWith("video") ? "Movies/TweeCameras" : "Download/TweeCameras");
        entry.put(MediaStore.MediaColumns.IS_PENDING,1);
        var resolver=activity.getContentResolver();
        Uri uri=resolver.insert(collection,entry);
        if (uri==null) throw new IOException("Opslaglocatie kan niet worden geopend.");
        try {
            try (OutputStream stream=resolver.openOutputStream(uri)) {
                if(stream==null) throw new IOException("Bestand kan niet worden geopend.");
                Files.copy(file.toPath(),stream);
            }
            ContentValues complete=new ContentValues();
            complete.put(MediaStore.MediaColumns.IS_PENDING,0);
            resolver.update(uri,complete,null,null);
        } catch(IOException | RuntimeException error) { resolver.delete(uri,null,null); throw error; }
    }

    private void fail(Consumer<String> failed,Exception error) {
        release();
        activity.runOnUiThread(() -> failed.accept("Opnamefout: "+error.getMessage()));
    }
    private void release() {
        generation++;
        if(camera!=null) { camera.close(); camera=null; }
        if(device!=null) { device.close(); device=null; }
        if(recorder!=null) { recorder.release(); recorder=null; }
        if(surface!=null) { surface.release(); surface=null; }
        active=false; timestamps.clear();
    }
    void abort() { worker.post(() -> {
        try { if(active) save(now(),true); }
        catch(Exception error) { android.util.Log.w("TweeCameras","Onderbroken video kon niet worden geëxporteerd",error); }
        finally { release(); }
    }); }
    void close() { abort(); thread.quitSafely(); }
}
