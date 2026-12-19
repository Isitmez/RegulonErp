package com.regulon.sewing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.LineAndon;
import com.regulon.sewing.domain.SewingBoard;
import com.regulon.sewing.persistence.AndonRepository;
import com.regulon.sewing.persistence.SewingLineRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * The line TV screen (andon): read-only line results for a day. Target, output, efficiency, WIP and the current work
 * come from {@link SewingService#board}; this service adds the output per local hour and the pace against the target.
 */
public final class AndonService implements AndonServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SewingService sewing;
    private final AndonRepository andon;
    private final SewingLineRepository lines;
    private final Clock clock;

    /** {@code clock} gives the local time used to measure how much of today's target should be done already. */
    public AndonService(TransactionManager transactions,Authorization authorization,SewingService sewing,AndonRepository andon,SewingLineRepository lines,Clock clock) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);this.sewing=Objects.requireNonNull(sewing);
        this.andon=Objects.requireNonNull(andon);this.lines=Objects.requireNonNull(lines);this.clock=Objects.requireNonNull(clock);
    }

    /** One line on {@code day}; an inactive line without output or work on that day is refused. */
    public LineAndon line(Session session,long lineId,LocalDate day) {
        id(lineId);if(day==null)invalid("Day is required");
        var hours=transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            lines.line(c,lineId).orElseThrow(()->missing("Sewing line"));
            return andon.hours(c,lineId,day);
        });
        var board=sewing.board(session,day);
        var today=board.lines().stream().filter(d->d.line().id()==lineId).findFirst()
                .orElseThrow(()->new RegulonException(ErrorCode.BUSINESS_RULE,"This sewing line is inactive"));
        return andon(board,today,hours);
    }

    /** Every active line on {@code day}, in the board's order (by code). */
    public List<LineAndon> lines(Session session,LocalDate day) {
        if(day==null)invalid("Day is required");
        var board=sewing.board(session,day);
        var active=board.lines().stream().filter(d->d.line().active()).toList();
        var hours=transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var result=new HashMap<Long,List<LineAndon.Hour>>();
            for(var d:active) result.put(d.line().id(),andon.hours(c,d.line().id(),day));
            return result;
        });
        return active.stream().map(d->andon(board,d,hours.get(d.line().id()))).toList();
    }

    private LineAndon andon(SewingBoard board,SewingBoard.LineDay today,List<LineAndon.Hour> hours) {
        long lineId=today.line().id();
        var current=board.work().stream().filter(w->Objects.equals(w.lineId(),lineId))
                .max(Comparator.comparingLong(SewingBoard.Work::available)).orElse(null);
        return new LineAndon(board.day(),today,current,hours,paceBp(board.day(),today,hours));
    }

    /**
     * Output ÷ the target pieces due so far, in basis points. A past day is measured against the whole target; today
     * against the part of the working day elapsed since the start of the first hour with output (at least one hour, at
     * most the line's working minutes). Null without a target, for a future day, or today before the first output.
     */
    private Integer paceBp(LocalDate day,SewingBoard.LineDay today,List<LineAndon.Hour> hours) {
        if(today.targetPieces()==null || today.targetPieces()==0)return null;
        var now=LocalDateTime.now(clock);
        int working=today.line().minutesPerDay();
        long minutes;
        if(day.isBefore(now.toLocalDate())) minutes=working;
        else if(day.isAfter(now.toLocalDate()) || hours.isEmpty()) return null;
        else {
            var start=day.atTime(hours.getFirst().hour(),0);
            minutes=Math.min(working,Math.max(60,Duration.between(start,now).toMinutes()));
        }
        double due=today.targetPieces()*(double)minutes/working;
        return (int)Math.round(today.output()*10_000.0/due);
    }
}
