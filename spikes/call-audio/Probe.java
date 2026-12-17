import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Looper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/**
 * Runs as adb's shell user (app_process), which holds CALL_AUDIO_INTERCEPTION. Asks whether this phone lets the
 * cell call's audio be taken out and put in, and during a call tries both.
 *
 *   check          isPstnCallAudioInterceptable()
 *   record <s>     during a call: read the far side's voice for s seconds and print its level each second
 *   inject <s>     during a call: play a 440 Hz tone into the call for s seconds
 */
public class Probe {
    static final String SHELL = "com.android.shell";

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        AudioManager am = audioManager();
        String mode = args.length > 0 ? args[0] : "check";
        int seconds = args.length > 1 ? Integer.parseInt(args[1]) : 10;
        System.out.println("pstn interceptable: " + am.getClass().getMethod("isPstnCallAudioInterceptable").invoke(am));
        System.out.println("mode: " + am.getMode());
        AudioFormat format = new AudioFormat.Builder().setSampleRate(16000)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
        if (!mode.equals("check")) {
            // Wait up to 10 minutes for a call to connect (MODE_IN_CALL), so the probe can start before you dial.
            for (int i = 0; i < 1200 && am.getMode() != AudioManager.MODE_IN_CALL; i++) Thread.sleep(500);
            System.out.println("in call: " + (am.getMode() == AudioManager.MODE_IN_CALL));
        }
        if (mode.equals("record")) {
            AudioRecord rec = (AudioRecord) am.getClass().getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat.class).invoke(am, format);
            System.out.println("downlink record state: " + rec.getState());
            rec.startRecording();
            short[] buf = new short[16000];
            for (int i = 0; i < seconds; i++) {
                int n = rec.read(buf, 0, buf.length);
                long sum = 0; int peak = 0;
                for (int j = 0; j < n; j++) { sum += (long) buf[j] * buf[j]; peak = Math.max(peak, Math.abs(buf[j])); }
                System.out.println("second " + (i + 1) + ": read " + n + " rms " + (n > 0 ? (int) Math.sqrt(sum / n) : 0) + " peak " + peak);
            }
            rec.stop(); rec.release();
        } else if (mode.equals("inject")) {
            AudioFormat out = new AudioFormat.Builder().setSampleRate(16000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
            AudioTrack track = (AudioTrack) am.getClass().getMethod("getCallUplinkInjectionAudioTrack", AudioFormat.class).invoke(am, out);
            System.out.println("uplink track state: " + track.getState());
            track.play();
            short[] tone = new short[16000];
            for (int j = 0; j < tone.length; j++) tone[j] = (short) (8000 * Math.sin(2 * Math.PI * 440 * j / 16000.0));
            for (int i = 0; i < seconds; i++) System.out.println("second " + (i + 1) + ": wrote " + track.write(tone, 0, tone.length));
            track.stop(); track.release();
        }
        System.exit(0);
    }

    /** An AudioManager whose calls are attributed to the shell package, the way scrcpy's server does it. */
    static AudioManager audioManager() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Constructor<?> c = at.getDeclaredConstructor();
        c.setAccessible(true);
        Object thread = c.newInstance();
        Field current = at.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        // getSystemContext needs a ConfigurationController, which a bare ActivityThread lacks (scrcpy does the same).
        Class<?> cc = Class.forName("android.app.ConfigurationController");
        Constructor<?> ccc = cc.getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
        ccc.setAccessible(true);
        Field controller = at.getDeclaredField("mConfigurationController");
        controller.setAccessible(true);
        controller.set(thread, ccc.newInstance(thread));
        Context system = (Context) at.getMethod("getSystemContext").invoke(thread);
        Context shell = new ContextWrapper(system) {
            @Override public String getPackageName() { return SHELL; }
            @Override public String getOpPackageName() { return SHELL; }
            @Override public AttributionSource getAttributionSource() {
                return new AttributionSource.Builder(2000).setPackageName(SHELL).build();
            }
            @Override public Context getApplicationContext() { return this; }
        };
        Constructor<AudioManager> ac = AudioManager.class.getDeclaredConstructor(Context.class);
        ac.setAccessible(true);
        return ac.newInstance(shell);
    }
}
