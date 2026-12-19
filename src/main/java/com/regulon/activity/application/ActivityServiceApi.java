package com.regulon.activity.application;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.activity.domain.ActivitySummary;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.*;

public interface ActivityServiceApi {
    List<ActivityEvent> list(Session session, String term, String module, int limit, int offset);
    List<ActivityEvent> search(Session session, String term, String module, String user, LocalDate from, LocalDate to, int limit, int offset);
    ActivitySummary summary(Session session, LocalDate from, LocalDate to);
    List<String> modules(Session session);
    List<String> users(Session session);
}
