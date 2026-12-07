package com.upcpocket.xiaoshizi.identity;

/** Resolves XiaoShizi dining sessions only, never a host account or campus credential. */
public interface DiningIdentity {
    Actor requireActor(String authorization);

    default Actor optionalActor(String authorization) {
        return authorization == null ? null : requireActor(authorization);
    }

    /** Local dining user identity, not a UPC account reference. */
    record Actor(String userId, String nickname) {}
}
