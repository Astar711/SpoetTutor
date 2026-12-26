-- Read-only projections. Names distinguish compact probes from production statements.
select 'finance.orderGap';
explain analyze select count(*) from (
  select o.id,o.code,o.total-o.refunded expected,sum(c.amount) actual
  from trade_order o left join trade_cash c on c.order_id=o.id
  where o.state in ('PAID','REFUNDED','REFUNDING','PARTIAL')
  group by o.id having actual is null or expected<>actual
) gaps;
select 'finance.channelGap';
explain analyze select count(*) from (
  select m.id,m.reference_id,m.amount,c.amount actual
  from trade_mock_channel m left join trade_cash c on c.reference_id=m.reference_id and c.channel='MOCK'
  where m.state='EXCEPTION' or (m.state='POSTED'
    and (c.id is null or c.amount<>m.amount or c.order_id<>m.order_id))
) gaps;
select 'workspace.utilization';
explain analyze select date_format(s.starts,'%Y-%m') period,s.campus,count(*) lessons,sum(s.capacity) seats,
  sum((select count(*) from booking_entry b where b.slot=s.id and b.state in ('BOOKED','PRESENT','DONE','ABSENT'))) occupied
  from booking_slot s where s.status<>'VOID' group by period,s.campus order by period desc limit 120;
select 'workspace.utilizationGrouped';
explain analyze select date_format(s.starts,'%Y-%m') period,s.campus,count(*) lessons,sum(s.capacity) seats,
  sum(coalesce(x.occupied,0)) occupied from booking_slot s left join
  (select slot,count(*) occupied from booking_entry where state in ('BOOKED','PRESENT','DONE','ABSENT') group by slot) x
  on s.id=x.slot where s.status<>'VOID' group by period,s.campus order by period desc limit 120;
select 'member.recent';
explain analyze select c.id,c.name,c.goal,c.parent from member_child c
  where c.parent in (select id from member_account where lifecycle='ACTIVE') order by c.id desc limit 500;
select 'member.exactName';
explain analyze select c.id,c.name,c.goal,c.parent from member_child c
  where c.name='学员1' and c.parent in (select id from member_account where lifecycle='ACTIVE') order by c.id desc limit 21;
select 'staff.substring';
explain analyze select a.id,a.name from member_account a where a.lifecycle='ACTIVE'
  and locate('audit0000000',concat_ws(' ',a.name,a.login,a.id))>0 order by a.id desc limit 21;
select 'booking.due';
explain analyze select id from trade_order o where state in ('PENDING','REVIEW') and expires<=now()
  and not exists(select 1 from ops_incident i where i.job='ORDER' and i.ref_id=o.id and (i.attempts>=6 or i.retry_at>now()))
  and not exists(select 1 from ops_job_claim c where c.job='ORDER' and c.ref_id=o.id and c.expires>now(3))
  order by o.expires,o.id limit 100;
select 'booking.reminders';
explain analyze select c.parent,p.name,s.starts,b.id from booking_slot s join course_product p on p.id=s.product
  join booking_entry b on b.slot=s.id join member_child c on c.id=b.child
  where b.state='BOOKED' and s.starts>now() and s.starts<=now()+interval 2 hour;
select 'pass.reminders';
explain analyze select c.parent,p.sport,p.id,p.expires from trade_pass p join member_child c on p.child=c.id
  where p.units>p.used+p.returned and p.expires>now() and p.expires<=now()+interval 7 day;
select 'orders.deep';
explain analyze select id,code,total,state from trade_order where id<21 order by id desc limit 20;
select 'teaching.child';
explain analyze select id,title,kind from teaching_record where child=10001 order by id desc limit 21;
select 'venue.campus';
explain analyze select id,name from resource_venue where campus=1 order by id desc limit 21;
select 'ops.claim';
explain analyze select id from ops_event where sent=0 and retry_at<=now() and attempts<6 order by retry_at,id limit 64 for update skip locked;
select 'ops.auditSearch';
explain analyze select id,uid,kind,action,ref_id,trace,created_at,reason from ops_audit
  where locate('audit-000000',concat_ws(' ',id,uid,kind,action,ref_id,trace))>0 order by id desc limit 21;

select 'member.listActual';
explain analyze select c.id,c.name,c.goal,c.age,c.media_blocked,c.share_caution,c.caution,c.grade,c.foundation,c.revision,c.parent,c.contact
from member_child c where c.parent in (select id from member_account where lifecycle='ACTIVE')
order by c.id desc limit 500;
select 'member.listOrdered';
explain analyze select c.id,c.name,c.goal,c.age,c.media_blocked,c.share_caution,c.caution,c.grade,c.foundation,c.revision,c.parent,c.contact
from member_child c straight_join member_account a on a.id=c.parent
where a.lifecycle='ACTIVE' order by c.id desc limit 500;
select 'member.pageOrdered';
explain analyze select c.id,c.name,c.goal,c.age,c.grade,c.revision,c.parent
from member_child c straight_join member_account a on a.id=c.parent
where a.lifecycle='ACTIVE' and c.id<10500 order by c.id desc limit 21;
select 'member.orderedSetDifference';
with current_rows as (
  select c.id from member_child c where c.parent in (select id from member_account where lifecycle='ACTIVE') order by c.id desc limit 500
), ordered_rows as (
  select c.id from member_child c straight_join member_account a on a.id=c.parent where a.lifecycle='ACTIVE' order by c.id desc limit 500
)
select count(*) from (select id from (select id from current_rows union all select id from ordered_rows) matches_ group by id having count(*)<>2) delta;
select 'usage.aggregateSetDifference';
with original as (
  select date_format(s.starts,'%Y-%m') period,s.campus,count(*) lessons,sum(s.capacity) seats,
  sum((select count(*) from booking_entry b where b.slot=s.id and b.state in ('BOOKED','PRESENT','DONE','ABSENT'))) occupied
  from booking_slot s where s.status<>'VOID' group by period,s.campus
), grouped_slots as (
  select date_format(s.starts,'%Y-%m') period,s.campus,count(*) lessons,sum(s.capacity) seats,
  sum(coalesce(x.occupied,0)) occupied from booking_slot s left join
  (select slot,count(*) occupied from booking_entry where state in ('BOOKED','PRESENT','DONE','ABSENT') group by slot) x
  on s.id=x.slot where s.status<>'VOID' group by period,s.campus
)
select count(*) from (select period,campus,lessons,seats,occupied from
 (select * from original union all select * from grouped_slots) z group by period,campus,lessons,seats,occupied having count(*)<>2) delta;
select 'ops.notice';
explain analyze select n.id,n.body,n.created_at,r.uid is not null seen from ops_notice n
left join ops_read_notice r on r.uid=2 and r.notice=n.id where n.recipient in(0,2) order by n.id desc limit 21;
select 'marketing.candidates';
explain analyze select c.id,c.state,c.owner,c.campaign,g.discount,g.expires,g.name,g.percent,g.threshold,g.product,g.campus
from marketing_coupon c join marketing_campaign g on g.id=c.campaign where c.owner=2 order by c.id desc limit 300;

-- ADMIN projection, all children. The previous-result subquery runs only on TEST rows.
select 'teaching.all';
explain analyze select t.id,t.child,c.name student,t.author,a.name writer,t.kind,t.title,t.body,t.result,
  t.unit,t.standard_id,t.points,t.created_at,case when t.photo is not null then 1 else 0 end has_photo,
  s.region,s.season,s.direction,s.target,
  case when t.kind='TEST' then (select p.result from teaching_record p
     where p.child=t.child and p.kind='TEST' and p.standard_id <=> t.standard_id
        and p.title=t.title and p.unit=t.unit and p.id<t.id order by p.id desc limit 1) end previous_result
from teaching_record t join member_child c on c.id=t.child
join member_account a on a.id=t.author left join teaching_standard s on s.id=t.standard_id
order by t.id desc limit 21;
select 'teaching.firstPageIds';
explain analyze select t.id,t.child,c.name student,t.author,a.name writer,t.kind,t.title,t.body,t.result,
  t.unit,t.standard_id,t.points,t.created_at,case when t.photo is not null then 1 else 0 end has_photo,
  s.region,s.season,s.direction,s.target
from (select id from teaching_record order by id desc limit 21) page_ids
join teaching_record t on t.id=page_ids.id join member_child c on c.id=t.child
join member_account a on a.id=t.author left join teaching_standard s on s.id=t.standard_id
order by t.id desc;
