alter table booking_entry add attendance_revision int not null default 0;
create table teaching_correction (
 id bigint primary key auto_increment, entry_id bigint not null, revision int not null,
 operator_id bigint not null, previous_state varchar(20) not null, new_state varchar(20) not null,
 reason varchar(160) not null, created_at datetime(3) not null default current_timestamp(3),
 unique key uk_correction_entry(entry_id,revision)
);
