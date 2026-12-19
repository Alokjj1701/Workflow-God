package io.workflowgod.core;

import java.util.List;
import java.util.Map;

/** Answers that steer a loan down its longest path, so every one of the 50 tasks runs. */
final class LoanOverrides {

    static final Map<String, Object> MAX_PATH = Map.ofEntries(
            Map.entry("branch_region", "North"),
            Map.entry("loan_amount", 300_000_000),
            Map.entry("loan_secured", true),
            Map.entry("borrower_industry", "Manufacturing"),
            Map.entry("fraud_score", 85),
            Map.entry("rate_deviation", true),
            Map.entry("collateral", List.of(
                    Map.of("collateral_type", "Property", "collateral_description", "Factory", "collateral_declared_value", 400_000_000),
                    Map.of("collateral_type", "Receivables", "collateral_description", "Book debts", "collateral_declared_value", 50_000_000))),
            Map.entry("guarantors", List.of(
                    Map.of("guarantor_name", "Ramesh Shah", "guarantor_relationship", "Promoter", "guarantor_pan", "ABCPS1234K", "guarantor_net_worth", 80_000_000))));

    private LoanOverrides() {
    }
}
