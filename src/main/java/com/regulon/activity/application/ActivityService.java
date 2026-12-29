package com.regulon.activity.application;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.activity.domain.ActivitySummary;
import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.reporting.domain.ReportPeriods;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Searchable, read-only activity history across all modules. */
public final class ActivityService implements ActivityServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ActivityRepository repository;

    public ActivityService(TransactionManager tx, Authorization auth, ActivityRepository repository) {
        this.transactions = Objects.requireNonNull(tx);
        this.authorization = Objects.requireNonNull(auth);
        this.repository = Objects.requireNonNull(repository);
    }

    public List<ActivityEvent> list(Session session, String term, String module, int limit, int offset) {
        return search(session, term, module, null, null, null, limit, offset);
    }

    /** Events matching every given filter (null = any): text, module, user name and a day range; newest first. */
    public List<ActivityEvent> search(Session session, String term, String module, String user, LocalDate from, LocalDate to, int limit, int offset) {
        page(limit, offset);
        String query = optional(term, "Search", 200), group = optional(module, "Module", 64), actor = optional(user, "User", 64);
        if (from != null && to != null && to.isBefore(from)) invalid("Choose a valid period");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return repository.search(c, query, group, actor, from, to, limit, offset);
        });
    }

    /**
     * Events per chart bucket, module and user in a period. {@code from} null = since the first event (the chart then
     * starts at the first event's day).
     */
    public ActivitySummary summary(Session session, LocalDate from, LocalDate to) {
        if (to == null || (from != null && to.isBefore(from))) invalid("Choose a valid period");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var counts = repository.counts(c, from, to);
            LocalDate start = from != null ? from : counts.stream().map(ActivityRepository.Count::day).min(Comparator.naturalOrder()).orElse(to);
            if (start.isAfter(to)) start = to;
            if (to.toEpochDay() - start.toEpochDay() > 3660) start = to.minusDays(3660);
            var buckets = ReportPeriods.buckets(start, to);
            long[] perBucket = new long[buckets.size()];
            var modules = new HashMap<String, Long>(); var people = new HashMap<String, Long>();
            long total = 0;
            for (var count : counts) {
                total += count.events();
                modules.merge(count.module(), count.events(), Long::sum);
                people.merge(count.user(), count.events(), Long::sum);
                int index = ReportPeriods.index(buckets, count.day());
                if (index >= 0) perBucket[index] += count.events();
            }
            var trend = new ArrayList<ActivitySummary.Point>();
            for (int i = 0; i < buckets.size(); i++) trend.add(new ActivitySummary.Point(buckets.get(i).label(), buckets.get(i).start(), buckets.get(i).end(), perBucket[i]));
            int users = (int) people.keySet().stream().filter(name -> !name.startsWith("Unknown")).count();
            return new ActivitySummary(start, to, total, users, trend, ranked(modules), ranked(people), repository.latest(c).orElse(null));
        });
    }

    public List<String> modules(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return repository.modules(c);
        });
    }

    /** User names that can appear in the history. */
    public List<String> users(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return repository.users(c);
        });
    }

    private static List<ActivitySummary.Share> ranked(Map<String, Long> counts) {
        var result = new ArrayList<ActivitySummary.Share>();
        counts.forEach((name, events) -> result.add(new ActivitySummary.Share(name, events)));
        result.sort(Comparator.comparingLong(ActivitySummary.Share::events).reversed().thenComparing(ActivitySummary.Share::name));
        return List.copyOf(result);
    }
}
