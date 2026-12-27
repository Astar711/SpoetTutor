package com.sportpay.wire;

/** Integer CNY cents. The sign is determined by the operation, never supplied independently. */
public record Transfer(String reference, long order, long cents) {
  public Transfer {
    if (order <= 0 || cents <= 0 || cents > 99_999_999_999_999L
        || !(reference.equals("PAY-" + order) || reference.equals("REV-" + order)
             || reference.matches("REF-[1-9][0-9]{0,18}")))
      throw new IllegalArgumentException("Invalid transfer");
  }

  public boolean debit() { return reference.startsWith("PAY-"); }

  public String line() { return reference + "," + order + "," + cents; }

  public static Transfer parse(String line) {
    var fields = line.split(",", -1);
    if (fields.length != 3) throw new IllegalArgumentException("Expected three fields");
    var transfer = new Transfer(fields[0], Long.parseLong(fields[1]), Long.parseLong(fields[2]));
    if (!transfer.line().equals(line)) throw new IllegalArgumentException("Non-canonical fields");
    return transfer;
  }
}
