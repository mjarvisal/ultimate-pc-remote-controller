package eu.pulzargames.remote;

import android.app.AlertDialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowBuild;

import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static android.content.DialogInterface.*;
import static eu.pulzargames.remote.GyroProfile.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Exercise the real Android dialogs and reload each saved selection from preferences. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class GyroEditorTest {
    private MainActivity a;
    private GyroEditor editor;
    private AlertDialog sheet;
    private int saves;

    @Before public void setup() {
        a = Robolectric.buildActivity(MainActivity.class).setup().windowFocusChanged(true).get();
        a.prefs.edit().clear().commit();
        editor = new GyroEditor(a,() -> saves++);
        open();
    }

    private void open() {
        editor.show();
        sheet = latest();
    }

    @After public void close() {
        editor.dismiss();
        idle();
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idleFor(80,TimeUnit.MILLISECONDS);
    }

    private static AlertDialog latest() {
        idle();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private static View find(View v, Predicate<View> match) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (match.test(v)) return v;
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) {
            View found = find(g.getChildAt(i),match);
            if (found != null) return found;
        }
        return null;
    }

    private static View root(AlertDialog dialog) { return dialog.getWindow().getDecorView(); }

    private static <T extends View> T control(AlertDialog dialog, Class<T> type, String label) {
        View v = find(root(dialog),x -> type.isInstance(x) && label.contentEquals(String.valueOf(x.getContentDescription())));
        assertNotNull(label,v);
        return type.cast(v);
    }

    private Button button(String text) {
        return (Button)find(root(sheet),v -> v instanceof Button b && text.contentEquals(b.getText()));
    }

    @Test public void connectedGyroIsOptInAndRespectsOverlayPriority() {
        editor.dismiss();
        a.options.show();
        sheet = latest();
        Switch hardware = (Switch)button("Forward a connected gamepad");
        Switch mix = (Switch)button("Mix phone gyro into connected gamepad");
        Switch overlay = (Switch)button("Virtual gamepad on touchpad");
        assertFalse(mix.isChecked());
        assertFalse(mix.isEnabled());
        hardware.performClick();
        assertTrue(mix.isEnabled());
        mix.performClick();
        overlay.performClick();
        assertFalse(hardware.isEnabled());
        assertFalse(mix.isEnabled());
        overlay.performClick();
        assertTrue(hardware.isEnabled());
        assertTrue(mix.isEnabled());
        assertTrue(mix.isChecked());
        click("Gyro profiles  ·  Off");
        AlertDialog picker = latest();
        select(picker,"Profile","Precision aim on LT");
        press(picker,BUTTON_POSITIVE);
        assertNotNull(button("Gyro profiles  ·  Precision aim on LT"));
        a.options.dismiss();
        idle();
        assertTrue(a.prefs.getBoolean("hardwareGyro",false));
        assertTrue(a.prefs.getBoolean("gamepad",false));
        assertFalse(a.prefs.getBoolean("virtualPad",true));
        assertEquals("scope",saved().active().id);
    }

    @Test public void foldDirectionsPersistIndependentlyAndKeepTheOldPortraitChoice() {
        editor.dismiss();
        ShadowBuild.setModel("SM-F971B");
        a.prefs.edit().putBoolean("invertPortraitY",false).apply();
        a.options.show();
        sheet = latest();
        assertFalse(((Switch)button("Inner screen · portrait")).isChecked());
        assertFalse(((Switch)button("Inner screen · landscape")).isChecked());
        assertFalse(((Switch)button("Cover screen · portrait")).isChecked());
        assertTrue(((Switch)button("Cover screen · landscape")).isChecked());
        click("Cover screen · portrait");
        click("Inner screen · landscape");
        a.options.dismiss();
        idle();
        assertTrue(a.air.inverted(AirMouse.Direction.COVER_PORTRAIT));
        assertTrue(a.air.inverted(AirMouse.Direction.COVER_LANDSCAPE));
        assertFalse(a.air.inverted(AirMouse.Direction.INNER_PORTRAIT));
        assertTrue(a.air.inverted(AirMouse.Direction.INNER_LANDSCAPE));
        a.options.show();
        sheet = latest();
        assertTrue(((Switch)button("Cover screen · portrait")).isChecked());
        assertTrue(((Switch)button("Inner screen · landscape")).isChecked());
        a.options.dismiss();
    }

    @Test public void ordinaryPhoneKeepsItsDefaultDirections() {
        editor.dismiss();
        ShadowBuild.setModel("SM-S938B");
        a.options.show();
        sheet = latest();
        assertNull(button("Cover screen · portrait"));
        assertTrue(((Switch)button("Invert vertical air mouse in portrait")).isChecked());
        assertFalse(((Switch)button("Invert vertical air mouse in landscape")).isChecked());
        a.options.dismiss();
    }

    @Test public void restoreCoverDefaultsKeepsInnerSettingsAndScreenOverride() {
        editor.dismiss();
        ShadowBuild.setModel("SM-F971B");
        a.prefs.edit().putInt(AirMouse.PANEL_KEY,AirMouse.INNER)
                .putBoolean("invertCoverPortraitY",true).putBoolean("invertCoverLandscapeY",false)
                .putBoolean("invertPortraitY",false).putBoolean("invertLandscapeY",true).apply();
        a.options.show();
        sheet = latest();
        click("Restore cover defaults");
        assertFalse(((Switch)button("Cover screen · portrait")).isChecked());
        assertTrue(((Switch)button("Cover screen · landscape")).isChecked());
        a.options.dismiss();
        idle();
        assertEquals(AirMouse.INNER,a.air.panel());
        assertFalse(a.air.inverted(AirMouse.Direction.COVER_PORTRAIT));
        assertTrue(a.air.inverted(AirMouse.Direction.COVER_LANDSCAPE));
        assertFalse(a.air.inverted(AirMouse.Direction.INNER_PORTRAIT));
        assertTrue(a.air.inverted(AirMouse.Direction.INNER_LANDSCAPE));
    }

    private void click(String text) {
        Button b = button(text);
        assertNotNull(text,b);
        b.performClick();
        idle();
    }

    private static void press(AlertDialog dialog, int button) {
        dialog.getButton(button).performClick();
        idle();
    }

    private static void select(AlertDialog dialog,String label,String choice) {
        Spinner s = control(dialog,Spinner.class,label);
        for (int i=0;i<s.getCount();i++) if (choice.equals(s.getItemAtPosition(i))) {
            s.setSelection(i);
            idle();
            return;
        }
        fail("Missing choice "+choice);
    }

    private void named(String action, String name) {
        click(action);
        AlertDialog dialog = latest();
        control(dialog,EditText.class,"Profile name").setText(name);
        press(dialog,BUTTON_POSITIVE);
        assertFalse(dialog.isShowing());
    }

    private AlertDialog editFirst() {
        View card = find(root(sheet),v -> String.valueOf(v.getContentDescription()).startsWith("Edit mapping 1,"));
        assertNotNull(card);
        card.performClick();
        return latest();
    }

    private GyroProfiles saved() { return GyroProfiles.load(a.prefs); }

    @Test public void defaultsOffPresetsAreImmutableAndCancelDiscardsEverything() {
        assertEquals("Off",control(sheet,Spinner.class,"Profile").getSelectedItem());
        select(sheet,"Profile","Steering wheel + pedals");
        assertNull(button("Rename"));
        assertNull(button("Delete profile"));
        assertNull(button("Add mapping"));
        named("Edit a copy","Rally");
        select(sheet,"Activation","Hold RB");
        press(sheet,BUTTON_NEGATIVE);
        assertEquals(0,saves);
        assertEquals("off",saved().selected);
        for (GyroProfile p : saved().profiles) assertTrue(p.preset);
        open();
        select(sheet,"Profile","Steering wheel + pedals");
        press(sheet,BUTTON_POSITIVE);
        assertEquals(1,saves);
        GyroProfile preset = saved().active();
        assertEquals("pedals",preset.id);
        assertEquals(3,preset.routes.size());
        assertEquals(Activation.ALWAYS,preset.activation);
    }

    @Test public void editCopyAndUseExactPercentagesWithAllMappingFields() {
        select(sheet,"Profile","Right stick aim");
        named("Edit a copy","Sniper");
        select(sheet,"Activation","Hold LT");
        AlertDialog route = editFirst();
        select(route,"Phone axis","Roll");
        select(route,"Motion","Angle");
        select(route,"Output","Mouse Y");
        select(route,"Direction","Negative only");
        select(route,"Mix with gamepad","Subtract");
        EditText sensitivity = control(route,EditText.class,"Sensitivity percent");
        SeekBar scale = control(route,SeekBar.class,"Sensitivity");
        EditText deadzone = control(route,EditText.class,"Dead zone percent");
        sensitivity.setText("401");
        press(route,BUTTON_POSITIVE);
        assertTrue(route.isShowing());
        assertNotNull(sensitivity.getError());
        sensitivity.setText("137");
        assertEquals(137,scale.getProgress());
        deadzone.setText("-1");
        press(route,BUTTON_POSITIVE);
        assertNotNull(deadzone.getError());
        control(route,SeekBar.class,"Dead zone").setProgress(17);
        assertEquals("17",deadzone.getText().toString());
        press(route,BUTTON_POSITIVE);
        assertEquals("off",saved().selected);
        press(sheet,BUTTON_POSITIVE);
        GyroProfile p = saved().active();
        assertFalse(p.preset);
        assertEquals("Sniper",p.name);
        assertEquals(Activation.LT,p.activation);
        assertEquals(2,p.routes.size());
        Route r = p.routes.get(0);
        assertEquals(Axis.ROLL,r.axis);
        assertEquals(Signal.ANGLE,r.signal);
        assertEquals(Target.MOUSE_Y,r.target);
        assertEquals(Polarity.NEGATIVE,r.polarity);
        assertEquals(Mix.SUBTRACT,r.mix);
        assertEquals(137,r.sensitivity);
        assertEquals(17,r.deadzone);
        for (GyroProfile other : saved().profiles) if (other.id.equals("stick"))
            assertEquals(Axis.YAW,other.routes.get(0).axis);
    }

    @Test public void validateNamesRequireOneRouteAndPersistNewProfile() {
        click("New profile");
        AlertDialog name = latest();
        EditText field = control(name,EditText.class,"Profile name");
        for (String invalid : new String[]{"  ","off","ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567"}) {
            field.setText(invalid);
            press(name,BUTTON_POSITIVE);
            assertTrue(name.isShowing());
            assertNotNull(field.getError());
        }
        field.setText("  Ohjaus  ");
        press(name,BUTTON_POSITIVE);
        press(sheet,BUTTON_POSITIVE);
        assertTrue(sheet.isShowing());
        assertEquals(0,saves);
        click("Add mapping");
        AlertDialog route = latest();
        select(route,"Output","Right trigger");
        select(route,"Direction","Positive only");
        control(route,EditText.class,"Sensitivity percent").setText("400");
        control(route,EditText.class,"Dead zone percent").setText("0");
        press(route,BUTTON_POSITIVE);
        press(sheet,BUTTON_POSITIVE);
        GyroProfile p = saved().active();
        assertEquals("Ohjaus",p.name);
        assertEquals(Activation.HOLD,p.activation);
        assertEquals(1,p.routes.size());
        Route r = p.routes.get(0);
        assertEquals(Target.RT,r.target);
        assertEquals(Polarity.POSITIVE,r.polarity);
        assertEquals(400,r.sensitivity);
        assertEquals(0,r.deadzone);
    }

    @Test public void duplicateRenameRemoveMappingAndConfirmDeletion() {
        select(sheet,"Profile","Flight yoke");
        named("Edit a copy","Pilot");
        named("Duplicate","Pilot 2");
        named("Rename","Helicopter");
        press(editFirst(),BUTTON_NEUTRAL);
        press(sheet,BUTTON_POSITIVE);
        assertEquals("Helicopter",saved().active().name);
        assertEquals(2,saved().active().routes.size());
        open();
        click("Delete profile");
        press(latest(),BUTTON_NEGATIVE);
        assertEquals("Helicopter",control(sheet,Spinner.class,"Profile").getSelectedItem());
        click("Delete profile");
        press(latest(),BUTTON_POSITIVE);
        press(sheet,BUTTON_POSITIVE);
        GyroProfiles data = saved();
        assertEquals("off",data.selected);
        assertEquals(1,data.profiles.stream().filter(p -> !p.preset).count());
        GyroProfile remaining = data.profiles.get(data.profiles.size()-1);
        assertEquals("Pilot",remaining.name);
        assertEquals(3,remaining.routes.size());
    }

    @Test public void defaultCopyNameFitsAndAvoidsExistingNames() {
        select(sheet,"Profile","Steering wheel");
        String name = "12345678901234567890123456🚀XYZA";
        named("Edit a copy",name);
        click("Duplicate");
        AlertDialog copy = latest();
        String candidate = control(copy,EditText.class,"Profile name").getText().toString();
        assertTrue(candidate.length() <= MAX_NAME);
        assertFalse(candidate.contains("\ud83d"));
        press(copy,BUTTON_POSITIVE);
        select(sheet,"Profile",name);
        click("Duplicate");
        AlertDialog next = latest();
        assertNotEquals(candidate,control(next,EditText.class,"Profile name").getText().toString());
        press(next,BUTTON_NEGATIVE);
        press(sheet,BUTTON_NEGATIVE);
        assertEquals(0,saves);
    }

    @Test public void enforceStorageLimitsAndDismissChildWithoutSaving() {
        editor.dismiss();
        idle();
        GyroProfiles data = saved();
        for (int i = 0; i < MAX_CUSTOM; i++) {
            data.selected = UUID.randomUUID().toString();
            data.profiles.add(new GyroProfile(data.selected,"Custom "+i,Activation.ALWAYS,
                    new ArrayList<>(Collections.nCopies(MAX_ROUTES,data.profiles.get(1).routes.get(0))),false));
        }
        data.save(a.prefs);
        open();
        assertNull(button("New profile"));
        assertNull(button("Duplicate"));
        assertNull(button("Add mapping"));
        AlertDialog route = editFirst();
        editor.dismiss();
        idle();
        assertFalse(route.isShowing());
        assertFalse(sheet.isShowing());
        assertEquals(0,saves);
    }
}
