package com.lifediary.app
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.google.gson.Gson
import java.time.Instant

data class EndPlan(val id: Long, val title: String, val endAt: String)
object EndNotifications {
    private const val CHANNEL = "event_end"
    private fun prefs(context: Context) = context.getSharedPreferences("end_alarms", 0)
    private fun manager(context: Context) = context.getSystemService(AlarmManager::class.java)
    private fun pending(context: Context, id: Long): PendingIntent =
        PendingIntent.getBroadcast(context, 0,
            Intent(context, EventEndReceiver::class.java).setAction("EVENT_END")
                .setData(Uri.parse("lifediary://event/$id")).putExtra("eventId", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "일정 종료", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "일정 종료 후 감정과 메모를 기록합니다."
            })
    }
    fun sync(context: Context, events: List<Schedule>) {
        MemoReminders.restore(context)
        channel(context)
        val reviewed=LocalStore.get(context).all("review",Review::class.java).mapNotNull{it.eventId}.toSet()
        val active = events.filter { it.notificationEnabled && it.endAt != null &&
            it.status != EventStatus.CANCELED && it.status != EventStatus.COMPLETED && it.id !in reviewed }
        val ids = active.map { it.id.toString() }.toSet()
        prefs(context).all.keys.filter { it.startsWith("plan-") && it.removePrefix("plan-") !in ids }
            .forEach { cancel(context, it.removePrefix("plan-").toLong()) }
        active.forEach { event ->
            val plan = EndPlan(event.id, event.title, event.endAt!!)
            manager(context).cancel(pending(context,event.id))
            prefs(context).edit().putString("plan-${event.id}", Gson().toJson(plan)).apply()
        }
        scheduleUpcoming(context)
    }
    fun cancel(context: Context, id: Long) {
        manager(context).cancel(pending(context,id))
        context.getSystemService(NotificationManager::class.java).cancel(id.toString(), 1)
        prefs(context).edit().remove("plan-$id").apply()
    }
    private fun schedule(context: Context, plan: EndPlan, catchUp: Boolean) {
        if (!prefs(context).getBoolean("enabled", true)) return
        if (prefs(context).getString("fired-${plan.id}", null) == plan.endAt) return
        val time = Instant.parse(plan.endAt).toEpochMilli()
        if (time <= System.currentTimeMillis()) {
            if (catchUp && System.currentTimeMillis() - time < 24 * 60 * 60 * 1000L) deliver(context, plan.id)
            return
        }
        val alarms = manager(context)
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending(context,plan.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending(context,plan.id))
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending(context,plan.id))
        }
    }
    fun restore(context: Context) {
        // Reconcile persisted alarms with authoritative device records after reboot or app restart.
        sync(context,LocalStore.get(context).schedules())
        prefs(context).all.filterKeys { it.startsWith("plan-") }.values.forEach {
            runCatching {
                val plan=Gson().fromJson(it as String,EndPlan::class.java)
                manager(context).cancel(pending(context,plan.id))
                if(!Instant.parse(plan.endAt).isAfter(Instant.now())) schedule(context,plan,true)
            }
        }
        scheduleUpcoming(context)
    }
    private fun scheduleUpcoming(context: Context) {
        // Keep Android's alarm queue bounded even when a timetable creates hundreds of occurrences.
        prefs(context).all.filterKeys {it.startsWith("plan-")}.values.mapNotNull {
            runCatching {Gson().fromJson(it as String,EndPlan::class.java)}.getOrNull()
        }.filter {Instant.parse(it.endAt).isAfter(Instant.now())}
            .sortedBy {Instant.parse(it.endAt)}.take(100).forEach {schedule(context,it,false)}
    }
    fun enabled(context: Context) = prefs(context).getBoolean("enabled",true)
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled",enabled).apply()
        if(enabled) restore(context)
        else prefs(context).all.keys.filter { it.startsWith("plan-") }.forEach {
            manager(context).cancel(pending(context,it.removePrefix("plan-").toLong()))
        }
    }
    fun deliver(context: Context, id: Long) {
        val db=LocalStore.get(context)
        val event=db.get("schedule",id,Schedule::class.java)
        if(event==null||!event.notificationEnabled||event.endAt==null||
            event.status==EventStatus.COMPLETED||event.status==EventStatus.CANCELED||db.get("review",id,Review::class.java)!=null) {
            cancel(context,id);scheduleUpcoming(context);return
        }
        val raw = prefs(context).getString("plan-$id", null) ?: return
        val plan = Gson().fromJson(raw,EndPlan::class.java)
        if(event.endAt!=plan.endAt) {sync(context,db.schedules());return}
        if (!enabled(context) || prefs(context).getString("fired-$id",null)==plan.endAt) return
        // A previously queued alarm can arrive just after the event was rescheduled.
        if (Instant.parse(plan.endAt).isAfter(Instant.now())) {
            schedule(context,plan,false)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {scheduleUpcoming(context);return}
        channel(context)
        val open = PendingIntent.getActivity(context,0,
            Intent(context,MainActivity::class.java).setData(Uri.parse("lifediary://review/$id"))
                .putExtra("reviewEventId",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        context.getSystemService(NotificationManager::class.java).notify(id.toString(),1,
            Notification.Builder(context,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle("${plan.title} 일정이 끝났어요").setContentText("오늘 일정은 어땠나요? 감정과 메모를 남겨보세요.")
                .setContentIntent(open).setAutoCancel(true).build())
        prefs(context).edit().putString("fired-$id",plan.endAt).apply()
        scheduleUpcoming(context)
    }
}
class EventEndReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "EVENT_END") EndNotifications.deliver(context,intent.getLongExtra("eventId",-1))
        else if(intent.action=="MEMO_REMINDER") MemoReminders.deliver(context,intent.getLongExtra("eventId",-1))
        else {EndNotifications.restore(context);MemoReminders.restore(context)}
    }
}
