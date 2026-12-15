package io.github.carlos3274.ledger_platform.transfer;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transfers")
class TransferController {

	private final TransferService transfers;

	TransferController(TransferService transfers) {
		this.transfers = transfers;
	}

	/** Calls only transfer(): fund() must never be reachable over HTTP. */
	@PostMapping
	ResponseEntity<TransferResponse> create(@RequestHeader("Idempotency-Key") UUID idempotencyKey,
			@Valid @RequestBody TransferRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(transfers.transfer(idempotencyKey, request));
	}

}
