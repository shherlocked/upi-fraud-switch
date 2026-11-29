package com.upiswitch.switchapi.fraud;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Thresholds for the fraud engine, bound to {@code fraud.*} in application.yml.
 */
@ConfigurationProperties(prefix = "fraud")
public class FraudProperties {

	/** Master switch: when false, no rules run and no flags are recorded. */
	private boolean enabled = true;

	private final HighAmount highAmount = new HighAmount();

	private final RapidRepeat rapidRepeat = new RapidRepeat();

	private final NewPayeeLargeAmount newPayeeLargeAmount = new NewPayeeLargeAmount();

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public HighAmount getHighAmount() {
		return highAmount;
	}

	public RapidRepeat getRapidRepeat() {
		return rapidRepeat;
	}

	public NewPayeeLargeAmount getNewPayeeLargeAmount() {
		return newPayeeLargeAmount;
	}

	public static class HighAmount {

		private BigDecimal threshold = new BigDecimal("50000.00");

		public BigDecimal getThreshold() {
			return threshold;
		}

		public void setThreshold(BigDecimal threshold) {
			this.threshold = threshold;
		}

	}

	public static class RapidRepeat {

		private int maxTransfers = 5;

		private int windowSeconds = 120;

		public int getMaxTransfers() {
			return maxTransfers;
		}

		public void setMaxTransfers(int maxTransfers) {
			this.maxTransfers = maxTransfers;
		}

		public int getWindowSeconds() {
			return windowSeconds;
		}

		public void setWindowSeconds(int windowSeconds) {
			this.windowSeconds = windowSeconds;
		}

	}

	public static class NewPayeeLargeAmount {

		private BigDecimal threshold = new BigDecimal("10000.00");

		public BigDecimal getThreshold() {
			return threshold;
		}

		public void setThreshold(BigDecimal threshold) {
			this.threshold = threshold;
		}

	}

}
