package io.github.carlos3274.ledger_platform.statement;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Opaque page marker: base64url (no padding) of the decimal seq of the last returned entry. */
final class StatementCursor {

	private StatementCursor() {
	}

	static String encode(long seq) {
		return Base64.getUrlEncoder().withoutPadding()
				.encodeToString(Long.toString(seq).getBytes(StandardCharsets.US_ASCII));
	}

	/** Throws IllegalArgumentException unless the cursor is exactly what encode returns for a positive seq. */
	static long decode(String cursor) {
		long seq = Long.parseLong(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII));
		// Encoding again rejects other spellings of the same number, such as "007", "+5" or padding.
		if (seq <= 0 || !encode(seq).equals(cursor)) {
			throw new IllegalArgumentException("Not a cursor");
		}
		return seq;
	}

}
