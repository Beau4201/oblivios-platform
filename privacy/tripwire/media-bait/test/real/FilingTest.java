package org.oblivios.tripwire.decoy;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.telephony.TelephonyManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/** The decoy people are filed as the provider files a real person now, also when only the filing changed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class FilingTest {
    /** The utilities of the contacts provider: another object after a change of the languages, here with the same labels. */
    private static final class Letters {
        final int bucket;
        Letters(int bucket) { this.bucket = bucket; }
        int bucketOf(String name) { return bucket; }
        String label(int bucket) { return "" + bucket; }
        List<String> labels() { return List.of("A", "B"); }
    }

    /** By reflection: before the repair of TW2-REV-35 the third part was the labels, and the test has to run there too. */
    private static DecoyRows.Phonebook phonebook(Letters letters) throws Exception {
        Constructor<?> parts = DecoyRows.Phonebook.class.getDeclaredConstructors()[0];
        Object third = parts.getParameterTypes()[2] == Supplier.class ? (Supplier<List<String>>) letters::labels : letters;
        return (DecoyRows.Phonebook) parts.newInstance((ToIntFunction<String>) letters::bucketOf, (IntFunction<String>) letters::label, third);
    }

    @SuppressWarnings("unchecked")
    private static SQLiteDatabase database(DecoyRows.Phonebook phonebook) throws Exception {
        Method method = TripwireDecoy.class.getDeclaredMethod("database", Context.class, TripwireDecoy.Kind.class, long.class,
                DecoyRows.Phonebook.class, Map.class);
        method.setAccessible(true);
        return ((Optional<SQLiteDatabase>) method.invoke(null, RuntimeEnvironment.getApplication(), TripwireDecoy.Kind.CONTACTS,
                7L, phonebook, Map.of())).orElseThrow(() -> new AssertionError("no decoy for this country"));
    }

    private static long bucket(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT DISTINCT phonebook_bucket FROM contacts", null)) {
            if (c.getCount() != 1 || !c.moveToFirst()) throw new AssertionError("buckets " + c.getCount());
            return c.getLong(0);
        }
    }

    @Test public void followsTheProvider() throws Exception {
        Locale.setDefault(new Locale("nl", "NL"));
        Shadows.shadowOf(RuntimeEnvironment.getApplication().getSystemService(TelephonyManager.class)).setSimCountryIso("nl");
        Letters before = new Letters(3);
        Letters after = new Letters(5);
        SQLiteDatabase db = database(phonebook(before));
        if (bucket(db) != 3) throw new AssertionError("filed under " + bucket(db));
        if (database(phonebook(before)) != db) throw new AssertionError("built again for the same provider");
        if (bucket(database(phonebook(after))) != 5) throw new AssertionError("still filed as before the change");
        if (database(phonebook(before)) != db) throw new AssertionError("the first is not kept");
    }
}
