-- Selection filters precede the descending primary-key cursor.
create index ix_product_active_kind_id on course_product(active,kind,id);
create index ix_coupon_owner_state_id on marketing_coupon(owner,state,id);
create index ix_closure_state_id on member_closure(state,id);
