package com.lifediary.app

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import java.time.Instant

data class MemoReminder(val id: Long,val at: String)
object MemoReminders {
    private fun prefs(c: Context)=c.getSharedPreferences("memo_alarms",0)
    private fun pending(c: Context,id: Long)=PendingIntent.getBroadcast(c,0,Intent(c,EventEndReceiver::class.java).setAction("MEMO_REMINDER").setData(Uri.parse("lifediary://memo/$id")).putExtra("eventId",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun save(c: Context,id: Long,at: Instant) {
        require(at>Instant.now()){ "리마인드는 미래 시각을 선택하세요." }
        val event=LocalStore.get(c).get("schedule",id,Schedule::class.java)
        require(event!=null&&event.status!=EventStatus.CANCELED&&event.status!=EventStatus.COMPLETED){"진행할 일정에만 리마인드를 설정할 수 있어요."}
        LocalStore.get(c).put("reminder",id,MemoReminder(id,at.toString()));restore(c)
    }
    fun cancel(c: Context,id: Long){
        c.getSystemService(AlarmManager::class.java).cancel(pending(c,id))
        c.getSystemService(NotificationManager::class.java).cancel("memo-$id",2)
        LocalStore.get(c).remove("reminder",id)
        prefs(c).edit().remove(id.toString()).apply()
    }
    fun restore(c: Context) {
        val db=LocalStore.get(c);val alarm=c.getSystemService(AlarmManager::class.java)
        // Cancel the old queue before selecting the next window, including deleted records.
        prefs(c).all.keys.forEach {key->key.toLongOrNull()?.let{alarm.cancel(pending(c,it))}}
        prefs(c).edit().clear().apply()
        val active=db.all("reminder",MemoReminder::class.java).filter {r->
            alarm.cancel(pending(c,r.id))
            val event=db.get("schedule",r.id,Schedule::class.java)
            if(event==null||event.status==EventStatus.CANCELED||event.status==EventStatus.COMPLETED){cancel(c,r.id);false} else true
        }
        active.sortedBy{Instant.parse(it.at)}.take(100).forEach {r->
            val time=Instant.parse(r.at).toEpochMilli().coerceAtLeast(System.currentTimeMillis()+1000)
                try {if(Build.VERSION.SDK_INT<31||alarm.canScheduleExactAlarms())alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending(c,r.id))else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending(c,r.id))}
                catch(_:SecurityException){alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending(c,r.id))}
            prefs(c).edit().putBoolean(r.id.toString(),true).apply()
        }
    }
    fun deliver(c: Context,id: Long) {
        val db=LocalStore.get(c);val plan=db.get("reminder",id,MemoReminder::class.java)?:return
        val s=db.get("schedule",id,Schedule::class.java)
        if(s==null||s.status==EventStatus.CANCELED||s.status==EventStatus.COMPLETED){cancel(c,id);restore(c);return}
        if(Instant.parse(plan.at)>Instant.now()){restore(c);return}
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return
        val manager=c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("memo_reminder","일정 메모 리마인드",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).setData(Uri.parse("lifediary://memo-open/$id")).putExtra("detailEventId",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify("memo-$id",2,Notification.Builder(c,"memo_reminder").setSmallIcon(android.R.drawable.ic_menu_my_calendar).setContentTitle(s.title).setContentText(s.memo.orEmpty().ifBlank{"일정 확인 시간입니다."}).setContentIntent(open).setAutoCancel(true).build())
        // Consume the plan without dismissing the notification just posted.
        c.getSystemService(AlarmManager::class.java).cancel(pending(c,id))
        db.remove("reminder",id);prefs(c).edit().remove(id.toString()).apply();restore(c)
    }
}
