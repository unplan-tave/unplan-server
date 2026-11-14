package com.unplan.unplanserver.demo;

import jakarta.persistence.*;
import lombok.*;

/** Demo execution journal. The receipt and schedule mutation commit in one transaction. */
@Entity
@Table(name = "demo_chat_receipt")
@Getter
@NoArgsConstructor
public class DemoReceipt {
    @Id @Column(length = 200) private String id;
    @Column(nullable = false, length = 64) private String fingerprint;
    @Column(nullable = false, columnDefinition = "text") private String response;
    public DemoReceipt(String id, String fingerprint, String response) {
        this.id = id; this.fingerprint = fingerprint; this.response = response;
    }
}
