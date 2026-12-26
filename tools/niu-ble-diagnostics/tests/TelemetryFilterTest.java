import com.sockc.motodash.niudiag.TelemetryFilter;
public class TelemetryFilterTest {
    static byte[] b(String s){return java.util.HexFormat.of().parseHex(s);}
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args) {
        check(TelemetryFilter.describe(b("5aa500070243333540f396")).contains("speed_candidate_kmh=13"));
        check(TelemetryFilter.describe(b("5aa500070243333540f296")).endsWith("payload=omitted"));
        check(TelemetryFilter.describe(new byte[20]).equals("len=20 payload=omitted"));
        check(TelemetryFilter.describe(b("5aa5000a0243336833343339bc96")).contains("raw_field=52"));
        check(TelemetryFilter.describe(b("5aa500070243333a29e196")).contains("raw_u8=41"));
        check(TelemetryFilter.lengthOnly(new byte[20]).equals("len=20 payload=omitted"));
        check(TelemetryFilter.descriptor(b("0100")).equals("cccd_mode=1"));
        check(TelemetryFilter.descriptor(b("abcd")).endsWith("payload=omitted"));
        System.out.println("PASS telemetry allowlist, checksum, authentication payload omission");
    }
}
