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
 @Autowired PaymentOrderRepository orders; @Autowired ClubService clubService; @Autowired MockMvc mvc;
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
 @Test void competingPaymentsProduceOnlyOneBooking() throws Exception {
  var a=booking.prepare(club.getId(),List.of(slot.getId()),"request-key-one");login(other);
  var b=booking.prepare(club.getId(),List.of(slot.getId()),"request-key-two");
  var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
  try {var f1=pool.submit(()->{gate.await();return booking.settle(a.getId(),100000).get("state");});var f2=pool.submit(()->{gate.await();return booking.settle(b.getId(),100000).get("state");});gate.countDown();
   var states=List.of(f1.get(15,TimeUnit.SECONDS),f2.get(15,TimeUnit.SECONDS));assertEquals(1,states.stream().filter("BOOKED"::equals).count());assertEquals(1,states.stream().filter("PAID_CONFLICT"::equals).count());
  }finally{pool.shutdownNow();}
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
