// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.util.ArrayList;

public final class HvsClassificationTest {
  public static void main(String[] args) {
    HvsClassification history = new HvsClassification();
    ArrayList<String> logs = new ArrayList<>();
    String address = "11:22:33:44:55:66";
    int[] reads = {0};
    HvsHeadphones.Reader reader = (key, words) -> {
      reads[0]++;
      if (key == 0) return -5;
      words[0] = -1;
      words[1] = -1;
      return 2;
    };
    int[] status = {0};
    int[] id = {19};
    Runnable apply = () -> {
      int result = history.write(1, 128, address, () -> status[0], () -> id[0], reader, logs::add);
      assert result == status[0];
    };
    apply.run();
    assert logs.isEmpty() && reads[0] == 0;
    status[0] = -3;
    apply.run();
    id[0]++;
    apply.run();
    assert reads[0] == 2 && logs.size() == 1;
    assert logs.get(0).equals("HVS CLASSIFY=1 javaStatus=-3 effectId=19 appRoute=0x80"
        + " addrSuffix=55:66 ready=GET(-5) wetBlocks=18446744073709551615");
    status[0] = -4;
    apply.run();
    history.write(1, 128, "99:22:33:44:55:66", () -> -4, () -> 21, reader, logs::add);
    assert logs.size() == 3;
    status[0] = 0;
    apply.run();
    apply.run();
    assert logs.size() == 4 && logs.get(3).contains("javaStatus=0");
    RuntimeException denied = new SecurityException();
    try {
      history.write(1, 128, address, () -> { throw denied; }, () -> { throw new IllegalStateException(); },
          (key, words) -> { throw new UnsupportedOperationException(); }, logs::add);
      throw new AssertionError("SET failure swallowed");
    } catch (SecurityException ex) {
      assert ex == denied;
    }
    assert logs.get(4).contains("threw=SecurityException effectId=IllegalStateException");
    assert logs.get(4).contains("ready=UnsupportedOperationException wetBlocks=UnsupportedOperationException");
    System.out.println("PASS HVS classification diagnostics");
  }
}
