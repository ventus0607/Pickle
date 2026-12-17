package javax.xml.bind;

/**
 * Minimal stand-in for the JDK's javax.xml.bind.DatatypeConverter, which is not part of Android.
 *
 * hwplib's HWPReader.class references DatatypeConverter.parseBase64Binary() in its (unused)
 * fromBase64String() method. Providing this one method lets ART verify and load HWPReader
 * without a missing-class failure; fromBase64String() also works as a side benefit.
 */
public final class DatatypeConverter {

    private DatatypeConverter() {
    }

    public static byte[] parseBase64Binary(String lexicalXSDBase64Binary) {
        if (lexicalXSDBase64Binary == null) return null;
        return android.util.Base64.decode(lexicalXSDBase64Binary, android.util.Base64.DEFAULT);
    }
}
