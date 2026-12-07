package com.upcpocket.xiaoshizi.catalog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** One source of truth for demo/official mode across catalog reads, reviews and seeding. */
@Component
public final class CatalogMode {
    private final boolean demo;

    CatalogMode(@Value("${xiaoshizi.demo-catalog:true}") boolean demo) {
        this.demo = demo;
    }

    public boolean demo() {
        return demo;
    }
}
