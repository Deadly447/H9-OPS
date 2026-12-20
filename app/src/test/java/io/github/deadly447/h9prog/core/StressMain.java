package io.github.deadly447.h9prog.core;
import java.util.*;
/** Heavier Bluetooth stress than the unit tests (5% lost writes, lost and late replies, 40% split
 *  replies, 3% blocks the radio ACKs but does not store). Run by hand: about 6 minutes. */
public class StressMain {
  public static void main(String[] a) throws Exception {
    Image mock = Image.fromImg(Golden.res("mock_route_gmrs.bin"));
    int ok=0, fail=0; long t0=System.currentTimeMillis();
    for (long seed=Long.getLong("from",100); seed<Long.getLong("to",112); seed++) {
      SimBle r = BleStressTest.radio(mock, seed);
      r.loseWrite=0.05; r.loseReply=0.05; r.lateReply=0.05; r.splitReply=0.4; r.failFlash=0.03;
      r.busyAfterEMs=150;   // as the real radio: slow after E
      try {
        Image got = new Clone(r).timeout(60).download(null);
        if (!Arrays.equals(got.bytes(), mock.bytes())) throw new AssertionError("read differs: " + why(mock.bytes(), got.bytes()));
        Image e = BleStressTest.edited(got);
        BleStressTest.writeJob(r, e);
        Image back = new Clone(r).timeout(60).download(null);
        if (!Arrays.equals(back.bytes(), e.bytes())) throw new AssertionError("write differs: " + why(e.bytes(), back.bytes()));
        ok++; System.out.println("seed "+seed+" OK  "+r.stats());
      } catch (Throwable x) { fail++; System.out.println("seed "+seed+" FAIL "+x+"  "+r.stats()); }
      r.close();
    }
    System.out.println(ok+" ok, "+fail+" failed, "+(System.currentTimeMillis()-t0)/1000+" s");
  }

  static String why(byte[] want, byte[] got) {
    if (want.length != got.length) return "length " + got.length + " not " + want.length + " (P2 window " + (got.length < want.length ? "missing)" : "extra)");
    for (int i = 0; i < want.length; i++) if (want[i] != got[i]) return String.format("first at 0x%04X", i - 8);
    return "?";
  }
}
