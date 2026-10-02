package com.lifediary.app

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import java.time.Instant

data class MemoReminder(val id: Long,val at: String)
object MemoReminders {
    private fun pending(c: Context,id: Long)=PendingIntent.getBroadcast(c,0,Intent(c,EventEndReceiver::class.java).setAction("MEMO_REMINDER").setData(Uri.parse("lifediary://memo/$id")).putExtra("eventId",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun save(c: Context,id: Long,at: Instant) {
        require(at>Instant.now()){ "리마인드는 미래 시각을 선택하세요." }
        LocalStore.get(c).put("reminder",id,MemoReminder(id,at.toString()));restore(c)
    }
    fun cancel(c: Context,id: Long){c.getSystemService(AlarmManager::class.java).cancel(pending(c,id));LocalStore.get(c).remove("reminder",id)}
    fun restore(c: Context) {
        val db=LocalStore.get(c);val alarm=c.getSystemService(AlarmManager::class.java)
        db.all("reminder",MemoReminder::class.java).sortedBy{it.at}.take(100).forEach {r->
            val event=db.get("schedule",r.id,Schedule::class.java)
            if(event==null||event.status==EventStatus.CANCELED){cancel(c,r.id)}
            else {val time=Instant.parse(r.at).toEpochMilli().coerceAtLeast(System.currentTimeMillis()+1000)
                try {if(Build.VERSION.SDK_INT<31||alarm.canScheduleExactAlarms())alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending(c,r.id))else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending(c,r.id))}
                catch(_:SecurityException){alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending(c,r.id))}
            }
        }
    }
    fun deliver(c: Context,id: Long) {
        val db=LocalStore.get(c);val plan=db.get("reminder",id,MemoReminder::class.java)?:return
        if(Instant.parse(plan.at)>Instant.now()){restore(c);return}
        val s=db.get("schedule",id,Schedule::class.java)?:return
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return
        val manager=c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("memo_reminder","일정 메모 리마인드",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).setData(Uri.parse("lifediary://memo-open/$id")).putExtra("detailEventId",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify("memo-$id",2,Notification.Builder(c,"memo_reminder").setSmallIcon(android.R.drawable.ic_menu_my_calendar).setContentTitle(s.title).setContentText(s.memo.orEmpty().ifBlank{"일정 확인 시간입니다."}).setContentIntent(open).setAutoCancel(true).build())
        cancel(c,id);restore(c)
    }
}
