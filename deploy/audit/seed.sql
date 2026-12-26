-- The digit CTE exists only in this connection. Scale without recursive CTE settings.
create temporary table seq(n int primary key);
insert into seq with digits(d) as (select 0 union all select 1 union all select 2 union all select 3 union all select 4 union all select 5 union all select 6 union all select 7 union all select 8 union all select 9) select n from (
  select 1+a.d+10*b.d+100*c.d+1000*e.d+10000*f.d n from digits a cross join
  digits b cross join digits c cross join digits e cross join digits f
) z where n>@lo and n<=@hi;
insert into member_account(id,login,hash,name)
 select 10000+n,concat('audit',n),'disabled-fixture',concat('家庭',n) from seq;
insert into member_role(uid,kind) select 10000+n,'STUDENT' from seq;
insert into member_child(id,parent,name,goal,age)
 select 10000+n,10000+n,concat('学员',n),'体能',12 from seq;
insert into member_closure(uid,state,eligible_at)
 select 10000+n,'WITHDRAWN',now() from seq where n<=800;
insert into booking_request(id,child,kind,detail,state)
 select n,10000+n,'SINGLE','fixture','OPEN' from seq where n<=2000;
insert into course_product(id,name,sport,kind,price,duration,units,cancel_hours,hold_minutes)
 select 10000+n,concat('产品',n),'体能','SINGLE',100,60,1,2,10 from seq where n%10=0;
insert into resource_venue(id,campus,name,fee,capacity,active)
 select 10000+n,1,concat('场地',n),0,2,1 from seq where n%50=0;
insert into trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,created_at)
 select n,concat('AUD-',n),10000+n,10000+n,if(n%5=0,2,1),'审查',100,0,0,2,'PAID',
 timestampadd(minute,n,'2020-01-01'),timestampadd(minute,n,'2020-01-01') from seq;
insert into trade_cash(id,order_id,reference_id,amount,channel)
 select n,n,concat('PAY-',n),100,'MOCK' from seq;
insert into trade_mock_channel(id,order_id,reference_id,amount,scenario,state,due)
 select n,n,concat('PAY-',n),100,'INSTANT','POSTED',now() from seq;
insert into trade_pass(id,origin,child,sport,duration,free_venue,units,expires)
 select n,n,10000+n,'体能',60,1,10,now()+interval 180 day from seq where n%5=0;
insert into booking_slot(id,series_id,product,coach,campus,venue,starts,ends,capacity,pay_mode,pay_rate)
 select n+10000,n+10000,1,3,1,1,timestampadd(hour,n,'2018-01-01'),timestampadd(hour,n+1,'2018-01-01'),1,'LESSON',20
 from seq where n%5<>0;
insert into booking_entry(slot,child,order_id,state,fulfilled_at,value_served)
 select n+10000,n+10000,n,'DONE',timestampadd(hour,n+1,'2018-01-01'),100 from seq where n%5<>0;
insert into teaching_record(id,child,author,kind,title,body)
 select n,n+10000,3,'TRAIN','体能训练','训练完成' from seq;
insert into finance_line(id,coach,source,amount,memo,period)
 select n,3,concat('ADJ-',n),20,'合成记录','2025-09' from seq;
insert into ops_audit(uid,kind,action,ref_id,trace)
 select 10000+n,'STUDENT','order',n,concat('audit-',n) from seq;
insert into ops_event(id,recipient,body,sent,delivered_at)
 select 100000+n,10000+n,'合成通知',1,now() from seq;
insert into ops_notice(id,recipient,body) select 100000+n,10000+n,'合成通知' from seq;
analyze table member_child,member_account,member_role,course_product,resource_venue,booking_request,
  booking_slot,booking_entry,trade_order,trade_cash,trade_mock_channel,trade_pass,
  teaching_record,finance_line,ops_audit,ops_event,ops_notice;

-- One old usable coupon followed by 320 unavailable coupons. This tests where filtering happens.
insert into marketing_campaign(id,name,discount,threshold,remaining,expires,target)
 select 100000+n,concat('audit-coupon-',n),10,20,1,now()+interval 90 day,2 from seq where n<=321;
insert into marketing_coupon(id,owner,campaign,state)
 select 100000+n,2,100000+n,if(n=1,'READY','USED') from seq where n<=321;
analyze table marketing_campaign,marketing_coupon;
