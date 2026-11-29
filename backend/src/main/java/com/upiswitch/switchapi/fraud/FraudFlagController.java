package com.upiswitch.switchapi.fraud;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/fraud-flags")
public class FraudFlagController {

	private final FraudFlagQueryService fraudFlagQueryService;

	public FraudFlagController(FraudFlagQueryService fraudFlagQueryService) {
		this.fraudFlagQueryService = fraudFlagQueryService;
	}

	@GetMapping
	public List<FraudFlagResponse> recentFlags(@RequestParam(required = false) Severity severity) {
		return fraudFlagQueryService.recentFlags(severity);
	}

}
