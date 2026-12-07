package com.upcpocket.xiaoshizi.identity;
import java.util.Map;

/** Internal CAS adapter boundary. The input is the server-keyed subject, after CAS verification. */
interface SchoolSessionIssuer {
    Map<String, Object> issueForVerifiedCas(String keyedSubject);
}
