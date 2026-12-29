# SportTutor ADD 架构图谱

<!-- 由 deploy/architecture/model.py 生成，修改 .arch 内的源图后用 --write 刷新。 -->
本页由 [Mermaid 源图](../../.arch/) 生成。上层读边界与业务，下层读状态与协议。点击图下的证据可回到源码。详见[审查与治理规则](./V40架构与复杂度审查.md)。

**系统与依赖**　[运行边界与两套账本](#context) · [编译期模块依赖](#modules) · [跨模块读写与行锁](#storage)

**业务主线**　[从试算到履约](#checkout) · [谁持有订单、席位与次数](#domain)

**关键机制**　[预约记录与出勤纠错](#entry) · [个人改期与整节调课的锁顺序](#reschedule) · [最后一个名额如何分配](#reserve) · [家庭注销与各模块清理责任](#closure) · [站内信的交付确认](#notification) · [教学影像写入与撤销](#photo) · [支付渠道展示与收款限制](#channel) · [订单状态如何改变](#order) · [一次权益的去向](#pass) · [退款的三条确认路径](#refund) · [查单、回调与迟到扣款](#remote) · [渠道任务的恢复边界](#task)

<a id="context"></a>

## 运行边界与两套账本

H5 打进主应用。两端小程序用同一组 HTTP 接口。主应用内八个模块同进程、同业务库。Redis 承载会话、缓存和限流，RabbitMQ 投递站内信。默认本地模拟收据也写业务库。虚线部分仅在显式开启的本地独立实验中存在。

~~~mermaid
flowchart LR
    Family["学员家庭"] --> Client["H5 与学员小程序"]
    Coach["教练"] --> Teacher["H5 与教练小程序"]
    Staff["运营与财务"] --> Web["管理端 H5"]
    Client --> App["SportTutor 主应用"]
    Teacher --> App
    Web --> App
    App --> Main[("业务 MySQL")]
    App --> Cache[("Redis")]
    App -->|投递事件编号| MQ["RabbitMQ"]
    MQ -->|消费| App
    App -.->|签名查单、提交、对账| Channel["独立模拟服务"]
    Channel -.->|签名回调| App
    Channel -.-> Ledger[("模拟账本 MySQL")]
~~~

[源图](../../.arch/system/context.mmd) · [index](../../frontend/src/pages/index/index.vue) · [SportTutorApplication](../../backend/sport-tutor-app/src/main/java/com/sporttutor/SportTutorApplication.java) · [compose](../../deploy/compose.yaml) · [Delivery](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Delivery.java) · [ChannelPump](../../backend/sport-tutor-app/src/main/java/com/sporttutor/order/ChannelPump.java) · [PayLab](../../backend/payment-simulator/src/main/java/com/sportpay/sim/PayLab.java) · [compose.paylab](../../deploy/compose.paylab.yaml)

<a id="modules"></a>

## 编译期模块依赖

箭头从使用方指向被依赖方，每条边代表至少一个已编译生产类的直接引用。主应用组装业务模块。公共模块含数据库工具。模拟服务与主应用只共享协议库，二者之间没有编译依赖。运行时回调、接口反向实现与 SQL 跨表访问另看专项图和审查。

~~~mermaid
flowchart TD
    app["app · 主应用"]
    member["member · 账号与家庭"]
    resource["resource · 资源"]
    booking["booking · 预约"]
    trade["trade · 交易与权益"]
    teaching["teaching · 履约"]
    finance["finance · 财务"]
    common["common · 公共能力"]
    payment-wire["payment-wire · 协议"]
    payment-simulator["payment-simulator · 模拟渠道"]
    app --> teaching
    app --> trade
    app --> resource
    app --> booking
    app --> member
    app --> finance
    app --> common
    app --> payment-wire
    teaching --> trade
    teaching --> booking
    teaching --> finance
    teaching --> member
    teaching --> common
    trade --> booking
    trade --> member
    trade --> finance
    trade --> common
    trade --> payment-wire
    resource --> member
    resource --> finance
    resource --> common
    member --> common
    booking --> common
    finance --> common
    payment-simulator --> payment-wire
~~~

[源图](../../.arch/system/modules.mmd) · [backend/pom](../../backend/pom.xml) · [sport-tutor-app/pom](../../backend/sport-tutor-app/pom.xml) · [FamilyMediaAdapter](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/FamilyMediaAdapter.java) · [ResourceCommands](../../backend/sport-tutor-resource/src/main/java/com/sporttutor/resource/api/ResourceCommands.java) · [payment-simulator/pom](../../backend/payment-simulator/pom.xml)

<a id="storage"></a>

## 跨模块读写与行锁

选取交易、预约、教学和会员的真实访问路径。实线表示在当前模块可定位的直接写入，虚线表示跨域读取或加锁。交易通过预约接口占位，预约通过本模块定义的契约请交易锁单。改期候选保留只读联查。教学负责照片业务写入，会员负责授权，应用仅在换钥时直接重写存量密文。图只标出所审查的路径，完整候选可用静态审查脚本复算。

~~~mermaid
flowchart LR
    Trade["交易"] --> Order[("订单与卡")]
    Trade -.->|退订试算读取或锁定| Entry[("预约和课次")]
    Booking["预约"] --> Entry
    Booking -.->|候选课次只读联查| Order
    Booking -.->|交易适配器在原事务锁单并复核权益| Trade
    Member["会员"] --> Account[("账号与学员")]
    App["应用协调"] -->|冻结账号、换钥| Account
    App -->|地点换钥| Entry
    App -->|仅在启动换钥时重写非空密文| Photo[("教学记录")]
    Teaching["教学"] -->|记录维护、附图、删图与撤销清理| Photo
    Teaching -.->|出勤及教练附图前加锁| Entry
~~~

[源图](../../.arch/system/storage.mmd) · [CheckoutService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java) · [OrderLifecycle](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/OrderLifecycle.java) · [EntryChanges](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/EntryChanges.java) · [SlotRescheduler](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SlotRescheduler.java) · [BookingTradePolicy](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/api/BookingTradePolicy.java) · [BookingTradePolicyAdapter](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/booking/BookingTradePolicyAdapter.java) · [Timetable](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Timetable.java) · [Reservations](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Reservations.java) · [RefundService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/refund/RefundService.java) · [PhotoStorage](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/PhotoStorage.java) · [TeachingMediaService](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/TeachingMediaService.java) · [PhotoAuthorization](../../backend/sport-tutor-member/src/main/java/com/sporttutor/member/api/PhotoAuthorization.java) · [Privacy](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Privacy.java) · [FamilyMediaAdapter](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/FamilyMediaAdapter.java) · [Closure](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Closure.java) · [audit](../../deploy/architecture/audit.py)

<a id="checkout"></a>

## 从试算到履约

两类下单入口共享命令事务。重复请求要匹配操作者、幂等键与请求内容。读试算不预订资源，写入时重新检查。占位、冻结和创建订单受同一事务保护。失败整体回滚。零元订单在创建事务内确认，有应付金额时另由收款流程确认。

~~~mermaid
flowchart TD
    Quote["只读试算"] --> Submit["提交确认金额"]
    Submit --> Check{"已处理的相同命令？"}
    Check -->|是| Replay["复用既有结果"]
    Check -->|否| Verify["核对家庭、产品、容量与成交价"]
    Verify --> Order["创建订单，记录成交条件"]
    Order -->|购买课时包| Pay["等待收款或零元确认"]
    Order -->|预约课程| Hold["占位，使用卡时冻结一次"]
    Hold --> Pay
    Pay -->|关闭| Release["撤销占位，解冻并检查候补"]
    Pay -->|购卡成功| Issue["发卡并记流水"]
    Pay -->|私教或固定班成功| Book["确认预约"]
    Pay -->|拼课支付成功| Group["等待或立即成团"]
    Group -->|人数满足| Book
    Group -->|到期未成团| Refund["解散并处理退款"]
    Book --> Done["签到完课或缺勤，持卡时核销"]
    Done -->|完课| Earn["登记课酬及适用提成"]
~~~

[源图](../../.arch/trade/checkout.mmd) · [Commands](../../backend/sport-tutor-app/src/main/java/com/sporttutor/Commands.java) · [OrderCommandController](../../backend/sport-tutor-app/src/main/java/com/sporttutor/order/OrderCommandController.java) · [CommandExecutor](../../backend/sport-tutor-app/src/main/java/com/sporttutor/CommandExecutor.java) · [CheckoutService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java) · [PaymentService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/PaymentService.java) · [SeatInventory](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SeatInventory.java) · [OrderLifecycle](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/OrderLifecycle.java) · [AttendanceService](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/AttendanceService.java)

<a id="domain"></a>

## 谁持有订单、席位与次数

连线表示业务关系。购卡订单和持卡上课的订单是两笔交易。售卡不占课次，约课可以另付教练或场地差额。收款、发卡与教学履约分时发生。拼课等成团与私教候补分别记录。

~~~mermaid
flowchart LR
    Family["学员家庭"] --> Student["学员"]
    Student --> Origin["购卡订单"]
    Origin -->|支付后发行| Card["课时卡"]
    Student --> Lesson["约课订单"]
    Lesson -->|成交快照| Offer["产品与优惠"]
    Lesson -->|一个或多个| Seat["学员预约"]
    Card -->|单次私教可冻结一次| Seat
    Seat --> Slot["课次"]
    Slot --> Resources["校区、教练与场地"]
    Seat -->|出勤与反馈| Service["教学履约"]
    Service -->|完课| Earnings["课酬与提成"]
    Origin --> Cash["收退款流水"]
    Lesson --> Cash
    Student -->|单次私教| Watch["候补邀请"]
    Watch -->|获邀后仍需下单| Lesson
~~~

[源图](../../.arch/trade/domain.mmd) · [OrderRepository](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/OrderRepository.java) · [CheckoutService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java) · [PassLedger](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/PassLedger.java) · [SeatInventory](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SeatInventory.java) · [Reservations](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Reservations.java) · [Waitlist](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Waitlist.java) · [AttendanceService](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/AttendanceService.java) · [LessonEarnings](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/LessonEarnings.java)

<a id="entry"></a>

## 预约记录与出勤纠错

画的是一条学员预约的状态。拼课的 WAIT 已支付并等待成团，私教候补在另一张表，获邀不会扣卡。私教改期只更换课次。固定班补课另建一条 BOOKED 记录，取消补课时撤销新记录并恢复原记录的请假资格。纠错要核对修订号，缺勤改完课不重复扣卡。

~~~mermaid
stateDiagram-v2
    [*] --> HOLD : 普通下单占位
    [*] --> BOOKED : 新增补课
    HOLD --> BOOKED : 私教或固定班收款
    HOLD --> WAIT : 拼课支付
    WAIT --> BOOKED : 已成团或达到门槛
    WAIT --> PAUSED : 申请退款
    PAUSED --> WAIT : 撤回或驳回后重新判断成团
    BOOKED --> LEAVE : 固定班请假
    LEAVE --> MOVED : 生成补课
    MOVED --> LEAVE : 取消补课
    BOOKED --> PRESENT : 签到
    PRESENT --> BOOKED : 撤销误签到
    PRESENT --> DONE : 完课
    BOOKED --> ABSENT : 缺勤
    ABSENT --> DONE : 缺勤纠错
    HOLD --> CANCEL : 已关单
    BOOKED --> CANCEL : 退订或取消补课
    PAUSED --> CANCEL : 退款成功
    WAIT --> CANCEL : 释放等待名额
    LEAVE --> CANCEL : 取消剩余课次
~~~

[源图](../../.arch/booking/impl/entry.mmd) · [SeatInventory](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SeatInventory.java) · [Waitlist](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Waitlist.java) · [Reservations](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Reservations.java) · [EntryChanges](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/EntryChanges.java) · [Attendance](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/domain/Attendance.java) · [AttendanceService](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/AttendanceService.java)

<a id="reschedule"></a>

## 个人改期与整节调课的锁顺序

图中省略命令幂等与账号锁。先确定候选范围，锁学员、订单和课次后再确认操作依据。多行按主键升序访问。交易适配器在调用方事务里工作，时间变化或名单不符要重新确认。通知、候补、审计及业务修改同事务回滚。

~~~mermaid
flowchart TD
    Move["个人改期或补课，读原预约"] --> Child["锁学员，多个按编号升序"]
    Shift["整节调课，验校区与名单"] --> Child
    Child --> Order["交易锁单并校验已付状态"]
    Order --> M["个人按编号锁原课和目标课"]
    Order --> S["整节共享读产品再锁课次"]
    M --> Source{"原预约和时间仍一致？"}
    S --> Roster{"课次和名单仍一致？"}
    Source -->|是| Seat["复核期限、卡、名额和冲突"]
    Source -->|否| Reject["回滚，提示刷新后确认"]
    Roster -->|否| Reject
    Roster -->|是| Class["复核权益、资源及学员冲突"]
    Seat --> Personal["变更预约，按需递补候补"]
    Class --> Whole["调课、改候补时限并通知"]
    Personal --> Audit["记录结果和审计后提交"]
    Whole --> Audit
~~~

[源图](../../.arch/booking/impl/reschedule.mmd) · [BookingCommandController](../../backend/sport-tutor-app/src/main/java/com/sporttutor/calendar/BookingCommandController.java) · [CommandExecutor](../../backend/sport-tutor-app/src/main/java/com/sporttutor/CommandExecutor.java) · [EntryChanges](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/EntryChanges.java) · [SlotRescheduler](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SlotRescheduler.java) · [BookingTradePolicy](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/api/BookingTradePolicy.java) · [BookingTradePolicyAdapter](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/booking/BookingTradePolicyAdapter.java) · [ResourceCalendar](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/ResourceCalendar.java) · [SeatInventory](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SeatInventory.java) · [ExtensionService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/ExtensionService.java) · [booking-locks](../../frontend/tests/booking-locks.mjs)

<a id="reserve"></a>

## 最后一个名额如何分配

展示持卡预约单次私教。锁保护持续到命令事务结束。预览不会为用户保留名额。候补只提供购买优先权。下单失败时，已写入的候补变更、订单、占位和冻结一起回滚。固定班按课次编号顺序锁定整组。

~~~mermaid
sequenceDiagram
    participant C as 下单命令
    participant O as 交易
    participant B as 预约
    participant P as 卡账本
    C->>O: 进入写事务，确认命令未执行
    O->>O: 锁定学员，核对归属和产品
    O->>B: 按课次编号锁定系列
    B->>B: 重查容量、候补优先权与学员时间
    alt 不满足预约条件
        B-->>C: 失败并回滚
    else 可以预约
        B-->>O: 返回可用课次
        O->>P: 锁卡并复查适用条件及余额
        O->>O: 重算价格并校验用户确认额
        O->>O: 保存订单和成交条件
        O->>B: 新建占位
        O->>P: 冻结一次，写余额日志
        O-->>C: 如零元则确认，命令结果和审计一并提交
    end
~~~

[源图](../../.arch/booking/impl/reserve.mmd) · [CommandExecutor](../../backend/sport-tutor-app/src/main/java/com/sporttutor/CommandExecutor.java) · [CheckoutService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java) · [Store](../../backend/sport-tutor-common/src/main/java/com/sporttutor/core/Store.java) · [SeatInventory](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/SeatInventory.java) · [Waitlist](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Waitlist.java) · [PassLedger](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/PassLedger.java) · [api](../../frontend/tests/api.mjs)

<a id="closure"></a>

## 家庭注销与各模块清理责任

提交时验证身份和阻塞项，最终批准时重新检查。有效权益、退款或未完的独立渠道任务会阻止注销。清理步骤由统一契约按所有者顺序执行，任一步失败要回滚。保留必要交易和审计记录。家庭注销与日常撤回影像授权是不同入口。

~~~mermaid
flowchart TD
    Begin["本人申请并复核身份"] --> Guard{"仍有阻塞项？"}
    Guard -->|有| Stop["拒绝申请"]
    Guard -->|无| Wait["冷静期，账号限制写入"]
    Wait -->|本人撤回或主管理员驳回| Active["恢复正常"]
    Wait -->|期满并明确批准| Lock["锁申请、账号、学员"]
    Lock --> Again{"再次通过检查？"}
    Again -->|否| Block["回滚，保留待处理状态"]
    Again -->|是| Teach["教学清理"]
    Teach --> Book["预约清理"]
    Book --> Trade["交易脱敏"]
    Trade --> Ops["运营数据清理"]
    Ops --> Member["会员信息匿名化"]
    Member --> Closed["申请关闭"]
~~~

[源图](../../.arch/system/impl/closure.mmd) · [Closure](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Closure.java) · [FamilyClosureStep](../../backend/sport-tutor-common/src/main/java/com/sporttutor/core/FamilyClosureStep.java) · [TeachingClosureStep](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/TeachingClosureStep.java) · [BookingClosureStep](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/BookingClosureStep.java) · [TradeClosureStep](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/TradeClosureStep.java) · [OperationsClosureStep](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/OperationsClosureStep.java) · [MemberClosureStep](../../backend/sport-tutor-member/src/main/java/com/sporttutor/member/internal/MemberClosureStep.java)

<a id="notification"></a>

## 站内信的交付确认

发布确认与收件成功是两件事。发布者按租约更新发送状态，缺少收件记录时可重新打开事件。自动投递次数有上限。消费者锁定事件并按事件编号去重，已脱敏的正文不会重新写入收件箱。

~~~mermaid
sequenceDiagram
    participant T as 业务事务
    participant D as 主库
    participant S as 发布任务
    participant Q as RabbitMQ
    participant C as 消费者
    T->>D: 业务变化与发件箱一起提交
    S->>D: 短事务领取一批事件
    S->>Q: 释放连接后投递事件编号
    Q-->>S: 确认或退回
    S->>D: 以租约为条件更新投递结果
    Q->>C: 可能重复交付
    C->>D: 同事务记录送达并写入收件箱
    alt 提交成功
        C-->>Q: 确认消费
    else 消费事务失败
        C-->>Q: 拒绝本次交付
    end
    S->>D: 检查超期已发送但未送达且缺收件的事件
~~~

[源图](../../.arch/system/impl/notification.mmd) · [Store](../../backend/sport-tutor-common/src/main/java/com/sporttutor/core/Store.java) · [Work](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Work.java) · [Delivery](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Delivery.java) · [OperationsClosureStep](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/OperationsClosureStep.java) · [DeliveryRetention](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/DeliveryRetention.java)

<a id="photo"></a>

## 教学影像写入与撤销

预检保存作者、学员授权版本和照片版本，处理图片时不持有数据库锁。家庭关闭再开启也会改变学员版本。照片版本只随附图或删除递增，密钥版本只用于保护密文。换钥仅更新旧版本且仍存在的照片。读图时可沿删图路径追问一份已通过预检的旧请求还能否提交。

~~~mermaid
flowchart TD
    Snapshot["教学与会员预检，保存版本"] --> Encode["应用在事务外解码、加密"]
    Encode --> Key["写事务核对密钥、账号和权限"]
    Key --> Child{"学员版本与授权仍有效？"}
    Child -->|是| Scope["教练须锁定有效授课关系"]
    Scope --> Change["按作者、学员和照片版本更新"]
    Change -->|更新一行并递增版本| Audit["同一事务写审计"]
    Audit -->|成功| Commit["提交"]
    Change -.->|更新零行| Abort["回滚"]
    Audit -.->|失败| Abort
    Child -.->|否| Abort
    Off["关闭或重新开启影像"] --> Profile["学员版本加一"]
    Off -->|仅关闭| Clear["清空已有照片，照片版本加一"]
    Delete["主家庭单张删除"] --> Clear
    Profile -.-> Child
    Clear -.->|旧版本失效| Change
~~~

[源图](../../.arch/teaching/impl/photo.mmd) · [MediaController](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/MediaController.java) · [PhotoProcessor](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/PhotoProcessor.java) · [PhotoStorage](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/PhotoStorage.java) · [TeachingMedia](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/api/TeachingMedia.java) · [TeachingMediaService](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/TeachingMediaService.java) · [TeachingAccess](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/TeachingAccess.java) · [PhotoAuthorization](../../backend/sport-tutor-member/src/main/java/com/sporttutor/member/api/PhotoAuthorization.java) · [Households](../../backend/sport-tutor-member/src/main/java/com/sporttutor/member/internal/Households.java) · [FamilyMediaAdapter](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/FamilyMediaAdapter.java) · [Privacy](../../backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Privacy.java) · [media-lab](../../frontend/tests/media-lab.mjs)

<a id="channel"></a>

## 支付渠道展示与收款限制

订单状态、旧凭证展示和当前渠道限制各有用途。两个入口都在 SQL 中读取同一组事实，只有待付单向前查找未解决凭证。旧客户端继续使用 channel_state。新客户端以 paymentBlocked 为准，缺少新字段时兼容旧版本。实际写入还要检查身份、订单状态等条件。

~~~mermaid
flowchart TD
    Dash["工作台订单，最多 300 条"] -->|授权后保留扁平字段| Read["交易模块查询"]
    Page["订单分页和详情"] -->|授权后返回订单摘要| Read
    Read --> Facts["PAY 任务、最新凭证、待付单未解决凭证"]
    Facts --> Legacy["channel_state 保留原映射与空值"]
    Facts --> Effective["channelState 与渠道阻断原因"]
    Legacy -.->|旧服务端回退| Buttons["前端显示提示与操作入口"]
    Effective -->|paymentBlocked 和 channelMessage| Buttons
    Buttons -->|提交付款、线下录入或模拟尝试| Lock["写事务先锁订单"]
    Lock --> Guard{"存在 PAY 任务或未解决凭证？"}
    Guard -->|有| Hold["拒绝重复尝试"]
    Guard -->|无| Continue["仍需满足该命令的业务条件"]
~~~

[源图](../../.arch/trade/impl/channel.mmd) · [Dashboard](../../backend/sport-tutor-app/src/main/java/com/sporttutor/Dashboard.java) · [OrderQueries](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/api/OrderQueries.java) · [OrderQueryService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/OrderQueryService.java) · [PaymentChannel](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/PaymentChannel.java) · [ChannelTasks](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/ChannelTasks.java) · [PaymentService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/PaymentService.java) · [catalog](../../frontend/src/catalog.js) · [PaymentChannelTest](../../backend/sport-tutor-app/src/test/java/com/sporttutor/order/PaymentChannelTest.java) · [api](../../frontend/tests/api.mjs) · [verify](../../deploy/payment/verify.mjs)

<a id="order"></a>

## 订单状态如何改变

状态名对应订单领域枚举。箭头列出允许迁移，具体动作还要通过权限、金额和时间检查。线下复核过期关闭时仍要核查实际收款。卡部分退回但未整卡退完时，订单回到已付。已有出勤的固定班中途退班才进入部分退班终态。

~~~mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> REVIEW : 提交线下凭证
    REVIEW --> PENDING : 驳回凭证
    REVIEW --> PAID : 另一人复核通过
    REVIEW --> CLOSED : 到期或拼课解散
    PENDING --> PAID : 零元或收款确认
    PENDING --> CLOSED : 取消、到期或解散
    PAID --> REFUNDING : 申请或触发退款
    REFUNDING --> PAID : 撤回、驳回或部分退卡
    REFUNDING --> PARTIAL : 已有出勤后退班
    REFUNDING --> REFUNDED : 完整退回
    CLOSED --> [*]
    PARTIAL --> [*]
    REFUNDED --> [*]
~~~

[源图](../../.arch/trade/impl/order.mmd) · [OrderState](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/domain/OrderState.java) · [OrderLifecycle](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/OrderLifecycle.java) · [PaymentService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/PaymentService.java) · [RefundService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/refund/RefundService.java) · [OrderRulesTest](../../backend/sport-tutor-app/src/test/java/com/sporttutor/order/OrderRulesTest.java)

<a id="pass"></a>

## 一次权益的去向

箭头表示次数在余额分区间的转移，同一张卡可同时有多个非零分区。五项非负且相加恒等于发行次数。卡已过期或条件不匹配时，即使有余额也不能约课。余额条件更新与日志同事务，延期审批只改变有效期。

~~~mermaid
flowchart LR
    Issued["发卡"] --> Available["可用"]
    Available -->|持卡预约| Frozen["预约冻结"]
    Frozen -->|取消或到期释放订单| Available
    Frozen -->|完课或缺勤| Used["已核销"]
    Available -->|申请退卡| Reserved["退款预占"]
    Reserved -->|驳回或撤回| Available
    Reserved -->|退款确认| Returned["已退回"]
~~~

[源图](../../.arch/trade/impl/pass.mmd) · [PassBalance](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/domain/PassBalance.java) · [PassLedger](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/PassLedger.java) · [ExtensionService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/ExtensionService.java) · [PassBalanceTest](../../backend/sport-tutor-app/src/test/java/com/sporttutor/passes/PassBalanceTest.java) · [AttendanceService](../../backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/internal/AttendanceService.java)

<a id="refund"></a>

## 退款的三条确认路径

画的是退款申请的业务路径。退款处理期间订单保持退款中。线下复核和渠道确认在同一事务内临时回到待审再完成，撤回也会复用驳回处理。确认前保留退卡预占。确认时验证原收款，核对失败则整个本地事务回滚。

~~~mermaid
flowchart TD
    Ask["申请，锁原单并重算金额"] --> Request["待审核 REQUEST"]
    Request -->|本人撤回或审核驳回| Restore["恢复订单、拼课资格或卡余额"]
    Request -->|线下收款，批准| Payout["待打款 PAYOUT"]
    Payout -->|经办登记凭证| Verify["待复核 VERIFY"]
    Verify -->|另一人核实| Finish["确认退款，写负向流水"]
    Request -->|独立渠道正额，批准| Sending["原路待确认 SENDING"]
    Sending -->|核对回调或查单| Finish
    Request -->|同库模拟或无需外部退回| Finish
    Finish -->|整退| Full["订单已退"]
    Finish -->|部分退卡| Paid["订单仍已付"]
    Finish -->|已出勤退班| Partial["订单部分退班"]
~~~

[源图](../../.arch/trade/impl/refund.mmd) · [RefundService](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/refund/RefundService.java) · [Reservations](../../backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/internal/Reservations.java) · [PassLedger](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/passbook/PassLedger.java) · [RemoteJournal](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/RemoteJournal.java) · [LedgerPostings](../../backend/sport-tutor-finance/src/main/java/com/sporttutor/finance/internal/LedgerPostings.java) · [verify](../../deploy/payment/verify.mjs)

<a id="remote"></a>

## 查单、回调与迟到扣款

仅限独立模拟支付。主库、模拟账本分别提交。受理不能当成到账。每次传输重新签名，自动重试沿用同一业务号。主动查单与回调共用落账事务。图中查单结果和异步回调可能任意先后到达。

~~~mermaid
sequenceDiagram
    participant O as 订单命令
    participant B as 主库事务
    participant W as 渠道工作线程
    participant P as 模拟服务与独立账本
    O->>B: 锁单，记录扣款意图
    B-->>O: 提交后返回已受理
    W->>B: 短事务领取，记录租约
    B-->>W: 释放锁与数据库连接
    W->>P: 按原业务号查单
    alt 找到匹配流水
        W->>B: 进入统一确认
    else 未找到且本次允许发起
        W->>P: 原号提交
        P->>P: 去重，独立提交
        opt 签名回调到达
            P-->>B: 验签防重放，进入统一确认
        end
    else 仅查询、冲突或通信异常
        W->>B: 依租约延后或转核查
    end
    opt 有确认结果
        B->>B: 锁订单再锁任务，校验归属和金额
        alt 已确认
            B->>B: 不重复入账
        else 仍然可付款
            B->>B: 收款、权益或预约、事件与任务完成一起提交
        else 关单或已过期
            B->>B: 生成独立冲回任务，不发卡
        end
    end
~~~

[源图](../../.arch/trade/impl/remote.mmd) · [ChannelPump](../../backend/sport-tutor-app/src/main/java/com/sporttutor/order/ChannelPump.java) · [RemoteJournal](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/RemoteJournal.java) · [ChannelTasks](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/ChannelTasks.java) · [ChannelLedger](../../backend/payment-simulator/src/main/java/com/sportpay/sim/ChannelLedger.java) · [ChannelEndpoint](../../backend/payment-simulator/src/main/java/com/sportpay/sim/ChannelEndpoint.java) · [ChannelWire](../../backend/payment-wire/src/main/java/com/sportpay/wire/ChannelWire.java) · [ChannelController](../../backend/sport-tutor-app/src/main/java/com/sporttutor/order/ChannelController.java)

<a id="task"></a>

## 渠道任务的恢复边界

任务覆盖扣款、退款和冲回。任务的 REVIEW 表示待核查，与订单的线下复核无关。半开探测未拿到租约时要释放探测资格。人工重查只查原号，即使查无记录也不发起付款。核查中的任务仍可接受匹配回执。冲回有自己的任务和业务号。

~~~mermaid
stateDiagram-v2
    [*] --> NEW
    NEW --> CANCELLED : 首次领取前已不可扣款
    NEW --> CHECK : 记录租约与尝试
    CHECK --> CHECK : 等待回调、延后重试或租约接管
    CHECK --> REVIEW : 冲突、次数耗尽或人工查无结果
    REVIEW --> CHECK : 根管理员带原因重查
    REVIEW --> DONE : 匹配回执确认
    CHECK --> DONE : 回调或主动查单确认
    DONE --> [*]
    CANCELLED --> [*]
~~~

[源图](../../.arch/trade/impl/task.mmd) · [RemoteJournal](../../backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/RemoteJournal.java) · [ChannelBreaker](../../backend/sport-tutor-app/src/main/java/com/sporttutor/order/ChannelBreaker.java) · [ChannelPump](../../backend/sport-tutor-app/src/main/java/com/sporttutor/order/ChannelPump.java) · [ChannelTest](../../backend/sport-tutor-app/src/test/java/com/sporttutor/order/ChannelTest.java) · [verify](../../deploy/payment/verify.mjs)
