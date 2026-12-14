package com.silungwe.helperai.momo;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** A bank-transfer request as far as the user has said it. Slots fill in over several turns. */
public final class BankTransferIntent {
    public BankDirectory.Bank bank;
    public BigDecimal amount;
    public String accountNumber;

    public List<String> missingFields() {
        List<String> m = new ArrayList<String>();
        if (bank == null) m.add("bank");
        if (accountNumber == null) m.add("account_number");
        if (amount == null) m.add("amount");
        return m;
    }

    public String toJson() {
        StringBuilder sb = new StringBuilder("{\"intent\":\"BANK_TRANSFER\",\"bank\":");
        sb.append(bank == null ? "null" : "\"" + bank.id + "\"");
        sb.append(",\"amount\":").append(amount == null ? "null" : amount.stripTrailingZeros().toPlainString());
        sb.append(",\"currency\":\"ZMW\",\"account_number\":");
        sb.append(accountNumber == null ? "null" : "\"" + accountNumber + "\"");
        sb.append(",\"missing_fields\":[");
        List<String> m = missingFields();
        for (int i = 0; i < m.size(); i++) sb.append(i > 0 ? "," : "").append('"').append(m.get(i)).append('"');
        return sb.append("]}").toString();
    }
}
