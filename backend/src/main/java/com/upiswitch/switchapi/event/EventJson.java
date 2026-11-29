package com.upiswitch.switchapi.event;

import java.math.BigDecimal;

/**
 * Shared JSON helpers for events. Amounts are rendered with {@link BigDecimal#toPlainString()} so
 * that a value such as 10000 never turns into scientific notation (1E+4) in a BigQuery load.
 */
public final class EventJson {

	private EventJson() {
	}

	public static String plainAmount(BigDecimal amount) {
		return amount == null ? null : amount.toPlainString();
	}

}
