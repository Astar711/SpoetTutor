-- Read-only replay for the disposable booking scale fixture.
EXPLAIN ANALYZE
      select /*+ JOIN_PREFIX(s) NO_BNL() */
        s.id,s.product,s.series_id,s.coach,s.campus,s.venue,s.starts,s.ends,s.capacity,
        s.minimum,s.deadline,s.request_id,s.place,s.status,p.name,p.kind,p.duration,p.sport,p.price,
        a.name teacher,v.name venue_name,coalesce(v.fee,0) fee,t.premium,c.parent requester,
      (select count(*) from booking_entry x where x.slot=s.id
        and x.state not in ('LEAVE','CANCEL','MOVED'))
         occupied from booking_slot s join course_product p on p.id=s.product
        join resource_coach t on t.id=s.coach join member_account a on a.id=s.coach
        left join resource_venue v on v.id=s.venue left join booking_request r on r.id=s.request_id
        left join member_child c on c.id=r.child
where s.starts>='2042-01-01' and s.status<>'VOID' and (s.request_id is null or p.kind='GROUP' or c.parent=2) and s.id=s.series_id and s.starts>now() and p.active=1 and t.active=1 and a.enabled=1 and (s.deadline is null or s.deadline>now() or s.status='FORMED') order by s.starts,s.id limit 21;
SHOW WARNINGS;

EXPLAIN ANALYZE
      select /*+ JOIN_PREFIX(s) NO_BNL() */
        s.id,s.product,s.series_id,s.coach,s.campus,s.venue,s.starts,s.ends,s.capacity,
        s.minimum,s.deadline,s.request_id,s.place,s.status,p.name,p.kind,p.duration,p.sport,p.price,
        a.name teacher,v.name venue_name,coalesce(v.fee,0) fee,t.premium,c.parent requester,
      (select count(*) from booking_entry x where x.slot=s.id
        and x.state not in ('LEAVE','CANCEL','MOVED'))
         occupied from booking_slot s join course_product p on p.id=s.product
        join resource_coach t on t.id=s.coach join member_account a on a.id=s.coach
        left join resource_venue v on v.id=s.venue left join booking_request r on r.id=s.request_id
        left join member_child c on c.id=r.child
where s.starts>='2042-01-01' and s.status<>'VOID' and (s.request_id is null or p.kind='GROUP' or c.parent=2) and s.product=1 and s.id<>1001 and s.request_id is null and s.starts>now() and s.status in ('OPEN','FORMED') and s.coach=3 and s.venue<=>1 and
      (select count(*) from booking_entry x where x.slot=s.id
        and x.state not in ('LEAVE','CANCEL','MOVED'))
      <s.capacity and coalesce((select child from booking_watch w where w.slot=s.id and w.state='OFFER'
                     and expires>now() limit 1),
                   (select child from booking_watch w where w.slot=s.id and w.state='WAIT'
                     order by turn_no,created_at,id limit 1),1)=1
           order by s.starts,s.id limit 33;
SHOW WARNINGS;

EXPLAIN ANALYZE
      select /*+ JOIN_PREFIX(s) NO_BNL() */
        s.id,s.product,s.series_id,s.coach,s.campus,s.venue,s.starts,s.ends,s.capacity,
        s.minimum,s.deadline,s.request_id,s.place,s.status,p.name,p.kind,p.duration,p.sport,p.price,
        a.name teacher,v.name venue_name,coalesce(v.fee,0) fee,t.premium,c.parent requester,
      (select count(*) from booking_entry x where x.slot=s.id
        and x.state not in ('LEAVE','CANCEL','MOVED'))
         occupied from booking_slot s join course_product p on p.id=s.product
        join resource_coach t on t.id=s.coach join member_account a on a.id=s.coach
        left join resource_venue v on v.id=s.venue left join booking_request r on r.id=s.request_id
        left join member_child c on c.id=r.child
where s.starts>='2042-01-01' and s.status<>'VOID' and (s.request_id is null or p.kind='GROUP' or c.parent=2) and s.starts>='2069-05-18' and s.starts<'2069-05-19' and s.id=s.series_id and s.starts>now() and p.active=1 and t.active=1 and a.enabled=1 and (s.deadline is null or s.deadline>now() or s.status='FORMED') order by s.starts,s.id limit 21;
SHOW WARNINGS;

EXPLAIN ANALYZE
      select /*+ JOIN_PREFIX(s) NO_BNL() */
        s.id,s.product,s.series_id,s.coach,s.campus,s.venue,s.starts,s.ends,s.capacity,
        s.minimum,s.deadline,s.request_id,s.place,s.status,p.name,p.kind,p.duration,p.sport,p.price,
        a.name teacher,v.name venue_name,coalesce(v.fee,0) fee,t.premium,c.parent requester,
      (select count(*) from booking_entry x where x.slot=s.id
        and x.state not in ('LEAVE','CANCEL','MOVED'))
         occupied from booking_slot s join course_product p on p.id=s.product
        join resource_coach t on t.id=s.coach join member_account a on a.id=s.coach
        left join resource_venue v on v.id=s.venue left join booking_request r on r.id=s.request_id
        left join member_child c on c.id=r.child
where s.starts>='2042-01-01' and s.status<>'VOID' and (s.request_id is null or p.kind='GROUP' or c.parent=2) and (s.starts>'2069-05-16 17:00:00' or (s.starts='2069-05-16 17:00:00' and s.id>100980)) and s.id=s.series_id and s.starts>now() and p.active=1 and t.active=1 and a.enabled=1 and (s.deadline is null or s.deadline>now() or s.status='FORMED') order by s.starts,s.id limit 21;
SHOW WARNINGS;
