package com.gopitch.GoPitch;
import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.service.*;
import com.gopitch.GoPitch.util.error.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

@SpringBootTest @AutoConfigureMockMvc
class BookingSecurityTests {
 @Autowired BookingService booking; @Autowired PaymentService payment; @Autowired UserService users;
 @Autowired UserRepository userRepo; @Autowired RoleRepository roles; @Autowired ClubRepository clubs;
 @Autowired PitchRepository pitches; @Autowired CalenderRepository calendars; @Autowired BillRepository bills;
 @Autowired PaymentOrderRepository orders; @Autowired CalendarHoldRepository holds; @Autowired ClubService clubService; @Autowired MockMvc mvc;
 User user,other;Club club;Pitch pitch;Calender slot;
 @BeforeEach void setup(){
  Role role=roles.findByName("USER").orElseGet(()->{Role r=new Role();r.setName("USER");r.setActive(true);return roles.save(r);});
  user=makeUser(role);other=makeUser(role);
  club=new Club();club.setName("Test Badminton");club.setAddress("Hòa Xuân");club.setPhoneNumber("0900000000");club.setUser(other);club.setTimeStart(LocalTime.of(5,0));club.setTimeEnd(LocalTime.of(23,0));club=clubs.save(club);
  pitch=new Pitch();pitch.setName("Cầu lông 1");pitch.setClub(club);pitch=pitches.save(pitch);
  slot=new Calender();slot.setPitch(pitch);slot.setStartTime(BookingService.now().toLocalDate().plusDays(1).atTime(19,0));slot.setEndTime(slot.getStartTime().plusHours(1));slot.setPrice(100000);slot=calendars.save(slot);login(user);
 }
 User makeUser(Role r){User u=new User();u.setName("Test User");u.setEmail(UUID.randomUUID()+"@example.test");u.setPassword("test-password-hash");u.setRole(r);return userRepo.save(u);}
 void login(User u){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u.getEmail(),null,List.of()));}
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 @Test void expiredOrderCannotCreatePaymentLink(){
  var order=booking.prepare(club.getId(),List.of(slot.getId()),"expired-test-key");
  order.setExpiresAt(Instant.now().minusSeconds(60));orders.save(order);
  var error=assertThrows(BadRequestException.class,()->payment.createPaymentLink(club.getId(),List.of(slot.getId()),"expired-test-key"));
  assertEquals("Đơn đã hết hạn, hãy tạo yêu cầu mới",error.getMessage());
 }
 @Test void serverPriceAndIdempotentSettlement(){
  var a=booking.prepare(club.getId(),List.of(slot.getId()),"request-key-one");
  assertEquals(100000,a.getAmount());assertEquals(a.getId(),booking.prepare(club.getId(),List.of(slot.getId()),"request-key-one").getId());
  assertThrows(BadRequestException.class,()->booking.settle(a.getId(),1));
  assertEquals("BOOKED",booking.settle(a.getId(),100000).get("state"));
  long count=bills.count();assertEquals("BOOKED",booking.settle(a.getId(),100000).get("state"));assertEquals(count,bills.count());
 }
 @Test void competingPreparesHoldSlotExclusively() throws Exception {
  var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
  try {
   var f1=pool.submit(()->{login(user);try{gate.await();return booking.prepare(club.getId(),List.of(slot.getId()),"hold-key-one").getId();}catch(BadRequestException e){return -1L;}finally{SecurityContextHolder.clearContext();}});
   var f2=pool.submit(()->{login(other);try{gate.await();return booking.prepare(club.getId(),List.of(slot.getId()),"hold-key-two").getId();}catch(BadRequestException e){return -1L;}finally{SecurityContextHolder.clearContext();}});
   gate.countDown();
   var results=List.of(f1.get(15,TimeUnit.SECONDS),f2.get(15,TimeUnit.SECONDS));
   assertEquals(1,results.stream().filter(id->id>0).count());
   assertEquals(1,results.stream().filter(id->id==-1L).count());
  }finally{pool.shutdownNow();}
 }
 @Test void expiredHoldReleasesSlotAndLateCallbackBecomesPaidConflict() {
  var orderA=booking.prepare(club.getId(),List.of(slot.getId()),"late-order-a");
  orderA.setExpiresAt(Instant.now().minusSeconds(60));orders.save(orderA);
  holds.findByOrderId(orderA.getId()).forEach(h->{h.setExpiresAt(Instant.now().minusSeconds(60));holds.save(h);});
  assertTrue(booking.expirePendingOrders()>=1);
  assertEquals("EXPIRED",orders.findById(orderA.getId()).orElseThrow().getState());
  assertTrue(holds.findByOrderId(orderA.getId()).isEmpty());

  login(other);
  var orderB=booking.prepare(club.getId(),List.of(slot.getId()),"fresh-order-b");
  assertEquals("BOOKED",booking.settle(orderB.getId(),100000).get("state"));

  // Callback thanh toán muộn cho đơn A sau khi hold hết hạn và đơn B đã đặt -> PAID_CONFLICT
  var lateResult=booking.settle(orderA.getId(),100000);
  assertEquals("PAID_CONFLICT",lateResult.get("state"));
  assertEquals("PAID_CONFLICT",orders.findById(orderA.getId()).orElseThrow().getState());
 }
 @Test void settleAllowsGracePeriodNearStartTime() {
  org.junit.jupiter.api.Assumptions.assumeTrue(BookingService.now().getHour() < 23,
          "Slot 60 phút bắt đầu 5 phút trước sẽ vượt qua 00:00 trong khung 23:00-23:59");
  var order=booking.prepare(club.getId(),List.of(slot.getId()),"grace-period-key");
  // Giả lập webhook về khi slot vừa bắt đầu 5 phút (vẫn trong grace period 15 phút)
  LocalDateTime started5MinAgo=BookingService.now().minusMinutes(5);
  slot.setStartTime(started5MinAgo);slot.setEndTime(started5MinAgo.plusHours(1));calendars.save(slot);
  var freshClub=clubs.findById(club.getId()).orElseThrow();
  freshClub.setTimeStart(LocalTime.of(0,0));freshClub.setTimeEnd(LocalTime.of(23,59));clubs.save(freshClub);
  var res=booking.settle(order.getId(),100000);
  assertEquals("BOOKED",res.get("state"));
 }
 @Test void cancelBookingReleasesSlotAndRequiresAdminRefundConfirm() {
  var order=booking.prepare(club.getId(),List.of(slot.getId()),"cancel-refund-key");
  var settled=booking.settle(order.getId(),100000);
  long billId=(Long)settled.get("billId");
  assertFalse(calendars.findById(slot.getId()).orElseThrow().isActive());

  var cancelled=booking.cancelBooking(billId);
  assertEquals("CANCELLED_REFUND_PENDING",cancelled.get("state"));
  assertTrue(calendars.findById(slot.getId()).orElseThrow().isActive());

  // User thường không được xác nhận hoàn tiền
  assertThrows(PermissionException.class,()->booking.confirmRefund(order.getId(),"REF-001"));

  // Admin xác nhận hoàn tiền kèm mã tham chiếu -> REFUNDED
  Role adminRole=roles.findByName("ADMIN").orElseGet(()->{Role r=new Role();r.setName("ADMIN");r.setActive(true);return roles.save(r);});
  User admin=makeUser(adminRole);login(admin);
  var refunded=booking.confirmRefund(order.getId(),"REF-2026-001");
  assertEquals("REFUNDED",refunded.get("state"));
  assertEquals("REF-2026-001",refunded.get("refundReference"));
 }
 @Test void staleAndWrongClubRejected(){assertThrows(BadRequestException.class,()->booking.validate(List.of(slot.getId()),club.getId()+1000,true));slot.setActive(false);calendars.save(slot);assertThrows(BadRequestException.class,()->booking.validate(List.of(slot.getId()),club.getId(),true));}
 @Test void nonContinuousSlotsRejected(){var second=new Calender();second.setPitch(pitch);second.setStartTime(slot.getStartTime().plusHours(2));second.setEndTime(second.getStartTime().plusHours(1));second.setPrice(100000);second=calendars.save(second);var ids=List.of(slot.getId(),second.getId());assertThrows(BadRequestException.class,()->booking.validate(ids,club.getId(),true));}
 @Test void otherOwnerCannotModify(){assertThrows(PermissionException.class,()->clubService.deleteClub(club.getId()));}
 @Test void forgedWebhookRejected(){assertThrows(BadRequestException.class,()->payment.handleWebhook(Map.of("success",true,"signature","fake","data",Map.of("orderCode",1,"amount",100000,"code","00"))));}
 @Test void signedWebhookIsIdempotentAndWrongAmountRejected() throws Exception {
  var order=booking.prepare(club.getId(),List.of(slot.getId()),"signed-test-key");
  var data=vn.payos.type.WebhookData.builder().orderCode(order.getId()).amount(100000).code("00").currency("VND")
    .description("GO-PITCH").accountNumber("test").reference("fixture").transactionDateTime("2026-11-03 12:00:00").paymentLinkId("fixture")
    .desc("success").counterAccountBankId("").counterAccountBankName("").counterAccountName("").counterAccountNumber("").virtualAccountName("").virtualAccountNumber("").build();
  var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
  Map<String,Object> payload=new HashMap<>();payload.put("success",true);payload.put("code","00");payload.put("desc","success");
  payload.put("data",mapper.convertValue(data,Map.class));payload.put("signature",vn.payos.util.SignatureUtils.createSignatureFromObj(data,"test"));
  payment.handleWebhook(payload);long count=bills.count();payment.handleWebhook(payload);assertEquals(count,bills.count());
  assertEquals("BOOKED",orders.findById(order.getId()).orElseThrow().getState());
  data.setAmount(1);payload.put("data",mapper.convertValue(data,Map.class));payload.put("signature",vn.payos.util.SignatureUtils.createSignatureFromObj(data,"test"));
  assertThrows(BadRequestException.class,()->payment.handleWebhook(payload));
 }
 @Test void browserPreflightAllowsPaymentKey() throws Exception {
  mvc.perform(options("/api/v1/payment/create-payment-link").header("Origin","http://localhost:5173").header("Access-Control-Request-Method","POST").header("Access-Control-Request-Headers","Idempotency-Key,Authorization,Content-Type"))
   .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","http://localhost:5173"));
 }
 @Test void userCannotAccessAdmin() throws Exception {mvc.perform(get("/api/v1/admin/users").with(jwt().jwt(j->j.subject(user.getEmail())))).andExpect(status().isForbidden());}
 @Test void disabledAccountRejected() throws Exception {user.setActive(false);userRepo.save(user);mvc.perform(get("/api/v1/clubs").with(jwt().jwt(j->j.subject(user.getEmail())))).andExpect(status().isUnauthorized());}
 @Test void registrationCannotChooseAdmin(){Role admin=roles.findByName("ADMIN").orElseGet(()->{Role r=new Role();r.setName("ADMIN");return roles.save(r);});var req=new com.gopitch.GoPitch.domain.request.auth.RegisterRequestDTO();req.setName("New User");req.setEmail(UUID.randomUUID()+"@example.test");req.setPassword("password123");req.setRoleId(admin.getId());assertEquals("USER",users.registerNewUser(req).getRole().getName());}
}
