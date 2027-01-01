package eu.pulzargames.remote;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import static eu.pulzargames.remote.PreviewRate.LIMITS;
import android.widget.*;
import java.util.Locale;
import java.util.function.IntFunction;

/** The remote and desktop owner can independently turn off hardware video. */
final class PreviewSettings {
    private static final String[] CODECS={"JPEG · no video encoder","H.264 if allowed","HEVC if allowed"};
    private final MainActivity a;
    private final LinearLayout body;
    private final SharedPreferences prefs;
    private final int mint=0xff93e7d6;
    PreviewSettings(MainActivity activity) {
        a=activity;prefs=a.prefs;body=new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(a.dp(22),a.dp(8),a.dp(22),a.dp(10));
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
    void show(){
        ScrollView scroll=new ScrollView(a);scroll.addView(body);
        PreviewRate current=PreviewRate.rate(prefs);
        TextView status=text(a.link.previewState(),false);status.setTextColor(mint);
        SeekBar fps=slider(5,120,current.fps,n->"Frame rate limit   "+n+" fps");
        SeekBar size=slider(0,LIMITS.length-1,Math.max(0,Math.min(LIMITS.length-1,prefs.getInt("videoSize",3))),n->"Resolution limit   "+LIMITS[n]+" px long edge");
        text("For use alongside Sunshine or Apollo, start with 10 fps and 4 Mbps. Local ink follows your hand between frames.",false);
        text("Video format",true);
        Spinner codec=new Spinner(a);
        ArrayAdapter<String> options=new ArrayAdapter<>(a,android.R.layout.simple_spinner_item,CODECS);
        options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        codec.setAdapter(options);codec.setSelection(current.codec);
        codec.setMinimumHeight(a.dp(48));codec.setContentDescription("Preferred preview codec");
        body.addView(codec);
        text("Hardware video requires Allow hardware video on Windows and a compatible phone. JPEG and GDI compatibility are capped at 15 fps. Bluetooth uses compact JPEG only.",false);
        SeekBar bitrate=slider(1,80,current.kbps/500,n->String.format(Locale.getDefault(),"Bandwidth target   %.1f Mbps",n*.5));
        Switch adaptive=new Switch(a);
        adaptive.setChecked(current.adaptive);
        adaptive.setText("Adapt to slower connections");
        adaptive.setMinHeight(a.dp(48));
        adaptive.setSwitchPadding(a.dp(12));
        body.addView(adaptive);
        text("Under load the preview can shrink or slow down. Zooming prioritizes source detail. Changing these limits leaves the controller connected.",false);
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Touch and drawing preview").setView(scroll)
            .setPositiveButton("Apply",(d,i)->{
                prefs.edit().putInt("videoCodec",codec.getSelectedItemPosition())
                    .putInt("videoFps",fps.getProgress()).putInt("videoKbps",bitrate.getProgress()*500)
                    .putInt("videoSize",size.getProgress()).putBoolean("adaptiveVideo",adaptive.isChecked()).apply();
                a.link.previewPreferencesChanged();
            }).setNegativeButton("Cancel",null).setNeutralButton("Reset",null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            codec.setSelection(1);fps.setProgress(10);bitrate.setProgress(8);size.setProgress(3);adaptive.setChecked(true);
        });
        Runnable refresh=new Runnable(){@Override public void run(){
            if(!dialog.isShowing())return;
            status.setText(a.link.previewState());status.postDelayed(this,800);
        }};
        dialog.setOnDismissListener(d->status.removeCallbacks(refresh));
        refresh.run();
    }
}
