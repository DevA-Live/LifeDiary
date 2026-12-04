package com.lifediary.sync;
import jakarta.persistence.*;
import java.util.UUID;
public final class SyncModels {
 @Entity(name="SyncSchedule") @Table(name="sync_schedules") public static class Row {
  @Id public UUID id; @Column(nullable=false) public UUID owner;
  public long revision; public boolean deleted;
  @Column(columnDefinition="TEXT") public String payload;
 }
 @Entity(name="SyncClock") @Table(name="sync_clocks") public static class Clock {
  @Id public UUID owner; @Column(name="clock_value") public long value;
 }
 @Entity(name="SyncReceipt") @Table(name="sync_receipts") public static class Receipt {
  @Id @Column(length=80) public String id; public String hash;
  @Column(nullable=false,columnDefinition="TEXT") public String result;
 }
}

