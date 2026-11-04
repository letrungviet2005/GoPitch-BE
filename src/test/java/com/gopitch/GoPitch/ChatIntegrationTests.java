package com.gopitch.GoPitch;
import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.service.*;
import com.gopitch.GoPitch.util.error.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Calls a REAL local FastAPI process and trained model, with isolated H2 fixtures. */
@SpringBootTest @EnabledIfSystemProperty(named="ai.integration",matches="true")
class ChatIntegrationTests {
 @Autowired ChatService chat;@Autowired ChatSessionRepository sessions;@Autowired UserRepository users;
 @Autowired RoleRepository roles;@Autowired ClubRepository clubs;@Autowired PitchRepository pitches;@Autowired CalenderRepository calendars;
 User first,second; Club club; List<Calender> slots=new ArrayList<>();
 @BeforeEach void setup(){
  var role=roles.findByName("USER").orElseGet(()->{var r=new Role();r.setName("USER");r.setActive(true);return roles.save(r);});
  first=user(role);second=user(role);login(first);
  club=new Club();club.setName("Sân thử tích hợp VKU");club.setAddress("Khu vực Hòa Xuân");club.setPhoneNumber("0900000000");club.setUser(first);club.setTimeStart(LocalTime.of(5,0));club.setTimeEnd(LocalTime.of(23,0));club=clubs.save(club);
  for(int court=0;court<2;court++){var p=new Pitch();p.setName("Cầu lông "+court);p.setClub(club);p=pitches.save(p);
   for(int h=19;h<=21;h++){var c=new Calender();c.setPitch(p);c.setStartTime(BookingService.now().toLocalDate().plusDays(1).atTime(h,0));c.setEndTime(c.getStartTime().plusHours(1));c.setPrice(100000);slots.add(calendars.save(c));}}
 }
 User user(Role r){var u=new User();u.setName("Chat Test");u.setEmail(UUID.randomUUID()+"@example.test");u.setPassword("test-password");u.setRole(r);return users.save(u);}
 void login(User u){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u.getEmail(),null,List.of()));}
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 Map<String,Object> say(String id,String text){return chat.chat(new ChatService.Request(id,text,null,false));}
 @Test @SuppressWarnings("unchecked") void localModelToDatabaseOptionsSelectionAndCheckout(){
  var r=say(null,"Tìm sân cầu lông ở VKU tối mai 19h trong hai tiếng");
  assertEquals("OPTIONS",r.get("state"));var options=(List<Map<String,Object>>)r.get("options");assertTrue(options.size()>=2);
  String id=(String)r.get("conversationId");r=say(id,"chọn phương án thứ hai");assertEquals("SELECTED",r.get("state"));
  r=say(id,"Xác nhận lựa chọn này");assertEquals("READY_TO_CHECKOUT",r.get("state"));var selected=(Map<String,Object>)r.get("checkout");assertEquals(options.get(1).get("id"),selected.get("id"));
  assertEquals(200000,((Number)selected.get("amount")).longValue());
  login(second);assertThrows(PermissionException.class,()->say(id,"chào"));
 }
 @Test @SuppressWarnings("unchecked") void weatherDoesNotChangeContextAndShiftInvalidatesOptions(){
  var r=say(null,"Tìm sân cầu lông ở VKU tối mai 19h trong hai tiếng");String id=(String)r.get("conversationId");var before=r.get("slots");
  r=say(id,"hôm nay có mưa không");assertEquals("OUT_OF_SCOPE",r.get("state"));
  var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
  assertEquals(mapper.valueToTree(before).toString(),mapper.valueToTree(r.get("slots")).toString());
  r=say(id,"muộn hơn nửa tiếng");assertEquals("NO_MATCH",r.get("state"));assertTrue(((List<?>)r.get("options")).isEmpty());
  assertEquals("19:30",((Map<String,Object>)r.get("slots")).get("time"));
 }
 @Test @SuppressWarnings("unchecked") void unavailableAfterSuggestionIsDetected(){
  var r=say(null,"Tìm sân cầu lông ở VKU tối mai 19h trong hai tiếng");var option=((List<Map<String,Object>>)r.get("options")).get(0);
  long calendarId=((Number)((List<?>)option.get("calendarIds")).get(0)).longValue();var c=calendars.findById(calendarId).orElseThrow();c.setActive(false);calendars.save(c);
  r=chat.chat(new ChatService.Request((String)r.get("conversationId"),"",(String)option.get("id"),false));assertEquals("STALE",r.get("state"));
 }
}
