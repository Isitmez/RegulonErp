package com.regulon.sewing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.routing.persistence.RoutingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.LineBalance;
import com.regulon.sewing.domain.LineBalancer;
import com.regulon.sewing.persistence.BalanceRepository;
import com.regulon.sewing.persistence.SewingLineRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * Operator-based line balancing (see {@link LineBalancer}): the line's active operators, the style's routing, each
 * operator's experience per machine type over the last 30 days and measured efficiency over their last 7 days with
 * scans. Nothing is stored; the plan is recomputed on every call.
 */
public final class BalanceService implements BalanceServiceApi {
    static final int EXPERIENCE_DAYS = 30, EFFICIENCY_DAYS = 7;
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final BalanceRepository balance;
    private final SewingLineRepository lines;
    private final RoutingRepository routing;
    private final ProductionRepository productions;
    private final Clock clock;

    public BalanceService(TransactionManager transactions, Authorization authorization, BalanceRepository balance, SewingLineRepository lines,
                          RoutingRepository routing, ProductionRepository productions, Clock clock) {
        this.transactions = Objects.requireNonNull(transactions); this.authorization = Objects.requireNonNull(authorization);
        this.balance = Objects.requireNonNull(balance); this.lines = Objects.requireNonNull(lines); this.routing = Objects.requireNonNull(routing);
        this.productions = Objects.requireNonNull(productions); this.clock = Objects.requireNonNull(clock);
    }

    /** Balances {@code productId} on the line; null picks the style with the most open work on the line. */
    public LineBalance balance(Session session, long lineId, Long productId) {
        id(lineId); if (productId != null) id(productId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var line = lines.line(c, lineId).orElseThrow(() -> missing("Sewing line"));
            var styles = balance.styles(c, lineId);
            if (styles.isEmpty()) throw rule("No style has sewing operations yet; add them on the product card");
            var style = productId == null ? styles.getFirst()
                    : styles.stream().filter(s -> s.productId() == productId).findFirst().orElseThrow(() -> rule("This style has no sewing operations"));
            var team = balance.operators(c, lineId);
            if (team.isEmpty()) throw rule("Line " + line.code() + " has no active operators; add them under Shop Floor › Operators");
            var experience = balance.experience(c, LocalDate.now(clock).minusDays(EXPERIENCE_DAYS));
            var output = balance.recentOutput(c, EFFICIENCY_DAYS);
            var operators = new ArrayList<LineBalancer.Operator>();
            for (var o : team) {
                long[] recent = output.get(o.id());
                Integer efficiency = recent == null || line.minutesPerDay() == 0 ? null
                        : (int) Math.round(recent[0] * 10.0 / (recent[1] * (double) line.minutesPerDay()));
                operators.add(new LineBalancer.Operator(o.id(), o.code(), o.name(), experience.getOrDefault(o.id(), Map.of()), efficiency));
            }
            var operations = routing.routing(c, style.productId()).steps().stream()
                    .map(s -> new LineBalancer.Operation(s.name(), s.machine().name(), s.samMilli())).toList();
            int efficiency = productions.efficiencyBp(c);
            return new LineBalance(line, style, efficiency, LineBalancer.balance(operations, operators, efficiency), styles);
        });
    }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
}
