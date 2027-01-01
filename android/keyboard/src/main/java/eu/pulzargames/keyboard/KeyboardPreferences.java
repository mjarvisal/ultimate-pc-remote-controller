package eu.pulzargames.keyboard;

import android.content.Context;
import android.content.SharedPreferences;

/** Local keyboard options shared by the setup screen and active input service. */
final class KeyboardPreferences {
    private final SharedPreferences store;
    private final boolean defaultAlternate;

    KeyboardPreferences(SharedPreferences store, boolean defaultAlternate) {
        this.store = store;
        this.defaultAlternate = defaultAlternate;
    }

    static KeyboardPreferences of(Context context) {
        boolean finnish = context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("fi");
        return new KeyboardPreferences(context.getSharedPreferences("pc-keyboard",Context.MODE_PRIVATE),finnish);
    }

    boolean vibrateOnKeypress() {
        return store.getBoolean("vibrateOnKeypress", true);
    }

    void setVibrateOnKeypress(boolean enabled) {
        store.edit().putBoolean("vibrateOnKeypress", enabled).apply();
    }

    KeyboardLayout alternative() {
        return KeyboardLayout.alternative(store.getString("alternative", "fi"));
    }

    void choose(KeyboardLayout layout) {
        if (layout != KeyboardLayout.US) store.edit().putString("alternative",layout.id).apply();
    }

    KeyboardLayout current() {
        // Keep the side selected by dev.4, independently of the choice of alternative.
        boolean old = store.getBoolean("fi",defaultAlternate);
        return store.getBoolean("useAlternative",old) ? alternative() : KeyboardLayout.US;
    }

    void activate(KeyboardLayout layout) {
        boolean alternate = layout != KeyboardLayout.US;
        SharedPreferences.Editor change = store.edit().putBoolean("useAlternative",alternate);
        if (alternate) change.putString("alternative",layout.id);
        change.apply();
    }
}
