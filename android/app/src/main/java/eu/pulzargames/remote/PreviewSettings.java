package eu.pulzargames.remote;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.View;
import static eu.pulzargames.remote.PreviewRate.LIMITS;
import android.widget.*;
import java.util.Locale;
import java.util.function.IntFunction;

/** Preview layout is local. The PC owner chooses the encoder. */
final class PreviewSettings {
    static final int DEFAULT_MARGIN=5;
    private static final int MAX_MARGIN=25;
    static int margin(SharedPreferences prefs) {
        return Math.max(0, Math.min(MAX_MARGIN, prefs.getInt("previewMargin",DEFAULT_MARGIN)));
    }
    private static final String[] CODECS={"JPEG · no video encoder","H.264 if allowed","HEVC if allowed"};
    private final MainActivity a;
    private final LinearLayout body;
    private final SharedPreferences prefs;
    private final Switch touchpad, adaptive;
    private final SeekBar margin, fps, size, bitrate;
    private final RadioGroup codec;

    // The tab stays attached when hidden. Poll only while its status is visible.
    private final class Status extends TextView implements Runnable {
        Status(MainActivity activity) {
            super(activity);
            setTextColor(0xff93e7d6);
            setTextSize(14);
            setPadding(0, a.dp(6), 0, a.dp(4));
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            removeCallbacks(this);
            if (visible) run();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(this);
            super.onDetachedFromWindow();
        }

        @Override public void run() {
            setText(a.link.previewState());
            postDelayed(this, 800);
        }
    }

    private TextView text(String content,boolean bold) {
        TextView t=new TextView(a);
        t.setText(content);
        t.setTextSize(bold?16:14);
        t.setTextColor(bold?0xfff3f7fa:0xffb8c6d0);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0,a.dp(bold?14:6),0,a.dp(4));
        body.addView(t);
        return t;
    }
    private SeekBar slider(int low,int high,int start,IntFunction<String> label) {
        TextView caption=text(label.apply(start),true);
        SeekBar slider=new SeekBar(a);
        slider.setMin(low);slider.setMax(high);slider.setProgress(start);
        slider.setMinimumHeight(a.dp(44));slider.setKeyProgressIncrement(1);
        slider.setContentDescription(caption.getText());
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar s,int n,boolean user){
                caption.setText(label.apply(n));slider.setContentDescription(caption.getText());
            }
            @Override public void onStartTrackingTouch(SeekBar s){}
            @Override public void onStopTrackingTouch(SeekBar s){}
        });
        body.addView(slider);
        return slider;
    }

    PreviewSettings(MainActivity activity, LinearLayout parent) {
        a = activity;
        prefs = a.prefs;
        body = parent;
        PreviewRate current = PreviewRate.rate(prefs);
        body.addView(new Status(a));
        touchpad = new Switch(a);
        touchpad.setChecked(prefs.getBoolean("touchpadPreview",false));
        touchpad.setText("Show preview on touchpad");
        touchpad.setMinHeight(a.dp(48));
        touchpad.setSwitchPadding(a.dp(12));
        body.addView(touchpad);
        text("Show the shared screen behind the touchpad. Swipes still move the pointer and two fingers scroll.",false);
        margin = slider(0,MAX_MARGIN,margin(prefs),n->"Preview margin   "+(n==0?"0% (0 px)":n+"% per side"));
        text("The image keeps its shape. Extra space can remain on two sides. Small margins may put controls over the picture.",false);
        fps = slider(5,120,current.fps,n->"Frame rate limit   "+n+" fps");
        size = slider(0,LIMITS.length-1,Math.max(0,Math.min(LIMITS.length-1,prefs.getInt("videoSize",3))),n->"Resolution limit   "+LIMITS[n]+" px long edge");
        text("For use alongside Sunshine or Apollo, start with 10 fps and 4 Mbps. Local ink follows your hand between frames.",false);
        text("Video format",true);
        codec = new RadioGroup(a);
        for (String name : CODECS) {
            RadioButton format = new RadioButton(a);
            format.setId(View.generateViewId());
            format.setText(name);
            format.setMinHeight(a.dp(48));
            codec.addView(format);
        }
        codec.check(codec.getChildAt(current.codec).getId());
        body.addView(codec);
        text("For H.264 or HEVC, choose FFmpeg (CPU, up to 30 fps) or Hardware video on Windows. JPEG and GDI compatibility are capped at 15 fps. Bluetooth uses compact JPEG only.",false);
        bitrate = slider(1,80,current.kbps/500,n->String.format(Locale.getDefault(),"Bandwidth target   %.1f Mbps",n*.5));
        adaptive = new Switch(a);
        adaptive.setChecked(current.adaptive);
        adaptive.setText("Adapt to slower connections");
        adaptive.setMinHeight(a.dp(48));
        adaptive.setSwitchPadding(a.dp(12));
        body.addView(adaptive);
        text("Under load the preview can shrink or slow down. Zooming prioritizes source detail. Changing these limits leaves the controller connected.",false);
    }

    void reset() {
        touchpad.setChecked(false);
        margin.setProgress(DEFAULT_MARGIN);
        codec.check(codec.getChildAt(1).getId());
        fps.setProgress(10);
        bitrate.setProgress(8);
        size.setProgress(3);
        adaptive.setChecked(true);
    }

    // Commit once when the settings sheet closes, never while dragging a slider.
    void save() {
        PreviewRate current = PreviewRate.rate(prefs);
        int format = codec.indexOfChild(codec.findViewById(codec.getCheckedRadioButtonId()));
        int kbps = bitrate.getProgress() * 500;
        boolean restart = current.codec != format || current.fps != fps.getProgress()
                || current.kbps != kbps || current.edge != LIMITS[size.getProgress()]
                || current.adaptive != adaptive.isChecked();
        if (!restart && prefs.getBoolean("touchpadPreview", false) == touchpad.isChecked()
                && margin(prefs) == margin.getProgress()) return;
        prefs.edit().putBoolean("touchpadPreview", touchpad.isChecked())
                .putInt("previewMargin", margin.getProgress())
                .putInt("videoCodec", format).putInt("videoFps", fps.getProgress())
                .putInt("videoKbps", kbps).putInt("videoSize", size.getProgress())
                .putBoolean("adaptiveVideo", adaptive.isChecked()).apply();
        if (restart) a.link.previewPreferencesChanged();
    }
}
