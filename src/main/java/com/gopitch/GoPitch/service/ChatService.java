package com.gopitch.GoPitch.service;
import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.util.error.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.text.Normalizer;
import java.util.*;

@Service
public class ChatService {
    private final ChatSessionRepository sessions;private final InternalAIClient ai;private final BookingService booking;
    private final ClubRepository clubs;private final CalenderRepository calendars;private final ObjectMapper json;
    public ChatService(ChatSessionRepository s,InternalAIClient a,BookingService b,ClubRepository c,CalenderRepository cal,ObjectMapper j){sessions=s;ai=a;booking=b;clubs=c;calendars=cal;json=j;}
    public static String norm(String s){return Normalizer.normalize(s.toLowerCase(Locale.ROOT).replace('đ','d'),Normalizer.Form.NFD).replaceAll("\\p{M}","").trim();}
    public record Request(String conversationId,String message,String optionId,boolean reset){}
    private Map<String,Object> readMap(String s){try{return json.readValue(s,new TypeReference<>(){});}catch(Exception e){throw new IllegalStateException(e);}}
    private List<Map<String,Object>> readOptions(String s){try{return json.readValue(s,new TypeReference<>(){});}catch(Exception e){throw new IllegalStateException(e);}}
    private String write(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException(e);}}
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String,Object> chat(Request r) {
        long uid=booking.currentUser().getId(); ChatSession session;
        if(r.conversationId()==null || r.conversationId().isBlank()) {
            session=new ChatSession();session.setId(UUID.randomUUID().toString());session.setUserId(uid);
        } else {
            session=sessions.lockOwned(r.conversationId(),uid).orElseThrow(() -> new PermissionException("Phiên không thuộc tài khoản này"));
            if(session.getExpiresAt().isBefore(Instant.now())) {session.setContextJson("{}");session.setOptionsJson("[]");session.setSelectedId(null);}
        }
        session.setExpiresAt(Instant.now().plusSeconds(1800));sessions.save(session);
        Map<String,Object> ctx=readMap(session.getContextJson());List<Map<String,Object>> options=readOptions(session.getOptionsJson());
        if(r.reset()) {ctx.clear();options.clear();session.setSelectedId(null);return reply(session,ctx,options,"Đã bắt đầu cuộc trao đổi mới.","COLLECTING",null);}
        if(r.optionId()!=null) return select(session,ctx,options,r.optionId(),false);
        String message=r.message()==null ? "" : r.message().trim();
        if(message.isEmpty() || message.length()>1000) throw new BadRequestException("Tin nhắn phải dài từ 1 đến 1000 ký tự");
        var analysis=ai.call("/chat/analyze",Map.of("message",message,"now",ZonedDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).toOffsetDateTime().toString()));
        String intent=String.valueOf(analysis.get("intent"));Map<String,Object> updates=new HashMap<>((Map<String,Object>)analysis.getOrDefault("slots",Map.of()));
        List<String> ambiguous=(List<String>)analysis.getOrDefault("ambiguities",List.of());
        String n=norm(message);
        // A rejected out-of-scope prediction must never mutate a date/location slot.
        if("out_of_scope".equals(analysis.get("proposedIntent"))) return reply(session,ctx,options,"Tôi chỉ hỗ trợ sân, lịch và giá. Bạn có thể hỏi lại về nhu cầu đặt sân.","OUT_OF_SCOPE",null);
        if(intent.equals("clarify") && "cancel".equals(analysis.get("proposedIntent"))) return reply(session,ctx,options,"Bạn muốn bắt đầu lại cuộc trao đổi? Dùng nút Bắt đầu lại; booking đã thanh toán không thay đổi.","CLARIFY",null);
        if(ambiguous.contains("negation")) return reply(session,ctx,options,"Bạn muốn bỏ lựa chọn hay sửa ngày, giờ? Chưa có đơn nào bị hủy.","CLARIFY",null);
        if(intent.equals("cancel")) {ctx.clear();options.clear();session.setSelectedId(null);return reply(session,ctx,options,"Đã hủy cuộc trao đổi. Booking đã thanh toán không thay đổi.","COLLECTING",null);}
        if(intent.equals("out_of_scope")) return reply(session,ctx,options,"Tôi hỗ trợ tìm sân và giá. Hủy hoặc hoàn tiền booking đã thanh toán cần liên hệ chủ sân.","OUT_OF_SCOPE",null);
        if(updates.containsKey("choice")) {
            int i=((Number)updates.get("choice")).intValue()-1;
            if(i<0 || i>=options.size()) return reply(session,ctx,options,"Số phương án không có trong danh sách hiện tại.","CLARIFY",null);
            return select(session,ctx,options,String.valueOf(options.get(i).get("id")),false);
        }
        if(intent.equals("confirm")) {
            if(session.getSelectedId()==null) return reply(session,ctx,options,"Bạn cần chọn một phương án trước.","CLARIFY",null);
            return select(session,ctx,options,session.getSelectedId(),true);
        }
        // Location resolution uses current database names/addresses, including short contextual answers.
        List<Club> all=clubs.findAll().stream().filter(Club::isActive).toList();
        String place=n.replaceFirst("^.*?\\b(?:sang|tai|o|gan|khu vuc|chuyen qua)\\s+","").replaceFirst("\\s+(?:toi|sang|chieu|ngay|hom|thu|luc|trong|choi|voi)\\b.*$","").trim();
        final String placeKey=place;
        var matched=all.stream().filter(c -> n.contains(norm(c.getName())) ||
            (placeKey.length()>=3 && !placeKey.contains("?") && !placeKey.matches(".*(mua|thoi tiet|bao nhieu|hom nay).*" ) && (norm(c.getAddress()).contains(placeKey)||norm(c.getName()).contains(placeKey)))).toList();
        if(!matched.isEmpty()) {ctx.put("location",place);ctx.put("clubIds",matched.stream().map(Club::getId).toList());}
        if(updates.containsKey("shiftMinutes")) {
            if(!ctx.containsKey("time")) return reply(session,ctx,options,"Bạn muốn đổi từ giờ bắt đầu nào?","CLARIFY",null);
            LocalTime old=LocalTime.parse(ctx.get("time").toString());long shift=((Number)updates.remove("shiftMinutes")).longValue();
            if(old.toSecondOfDay()+shift*60<0 || old.toSecondOfDay()+shift*60>=86400) return reply(session,ctx,options,"Thay đổi này vượt ngày hiện tại. Hãy chọn lại ngày và giờ.","CLARIFY",null);
            updates.put("time",old.plusMinutes(shift).toString());
        }
        boolean changed=!updates.isEmpty() || !matched.isEmpty();
        if(changed) {ctx.putAll(updates);options=new ArrayList<>();session.setSelectedId(null);}
        if(!ambiguous.isEmpty()) return reply(session,ctx,options,ambiguous.contains("budgetUnit") ? "Ngân sách là mỗi giờ hay tổng tiền cả buổi?" : "Bạn vui lòng ghi rõ ngày hợp lệ và giờ sáng hoặc tối.","CLARIFY",null);
        if(intent.equals("clarify") && !changed) return reply(session,ctx,options,"Tôi chưa hiểu rõ. Bạn muốn tìm sân, hỏi giá hay sửa điều kiện?","CLARIFY",null);
        if(intent.equals("greet") || intent.equals("help")) return reply(session,ctx,options,ai.call("/chat/render",Map.of("intent",intent)).get("reply").toString(),"COLLECTING",null);
        if(((Number)ctx.getOrDefault("courtCount",1)).intValue()!=1) return reply(session,ctx,options,"Hiện mỗi yêu cầu đặt một sân. Bạn muốn tiếp tục với một sân không?","CLARIFY",null);
        if(!ctx.containsKey("sport")) return reply(session,ctx,options,"Bạn muốn chơi cầu lông, pickleball hay bóng đá?","COLLECTING",null);
        if(!ctx.containsKey("clubIds")) return reply(session,ctx,options,"Bạn muốn chơi ở CLB hoặc khu vực nào? Hãy dùng tên địa điểm trong danh sách sân.","COLLECTING",null);
        if(intent.equals("info")) {
            var ids=(List<Number>)ctx.get("clubIds");String detail=all.stream().filter(c->ids.stream().anyMatch(id->id.longValue()==c.getId())).map(c->c.getName()+": "+c.getAddress()+", "+c.getTimeStart()+"–"+c.getTimeEnd()+", ĐT "+c.getPhoneNumber()).reduce((a,b)->a+"; "+b).orElse("Không tìm thấy CLB hoạt động.");
            return reply(session,ctx,options,detail,"COLLECTING",null);
        }
        for(String required:List.of("date","durationMinutes")) if(!ctx.containsKey(required)) return reply(session,ctx,options,required.equals("date") ? "Bạn muốn chơi ngày nào?" : "Bạn muốn chơi bao lâu? Lịch hiện dùng các slot 60 phút.","COLLECTING",null);
        if(!ctx.containsKey("time") && !ctx.containsKey("windowStart")) return reply(session,ctx,options,"Bạn muốn bắt đầu lúc mấy giờ? Ghi rõ sáng hoặc tối.","COLLECTING",null);
        if(ctx.containsKey("budget") && !ctx.containsKey("budgetUnit")) return reply(session,ctx,options,"Ngân sách tính mỗi giờ hay tổng tiền?","CLARIFY",null);
        int duration=((Number)ctx.get("durationMinutes")).intValue();
        if(duration<60 || duration>720 || duration%60!=0) return reply(session,ctx,options,"Lịch dùng slot 60 phút. Hãy chọn thời lượng 60, 120 phút hoặc bội số 60; tôi chưa tự đổi thời lượng của bạn.","CLARIFY",null);
        options=search(ctx,duration);
        String answer=ai.call("/chat/render",Map.of("intent",intent,"candidates",options)).get("reply").toString();
        return reply(session,ctx,options,answer,options.isEmpty()?"NO_MATCH":"OPTIONS",null);
    }
    private List<Map<String,Object>> search(Map<String,Object> ctx,int minutes) {
        LocalDate date=LocalDate.parse(ctx.get("date").toString());
        if(date.isBefore(BookingService.now().toLocalDate()) || date.isAfter(BookingService.now().toLocalDate().plusDays(90))) throw new BadRequestException("Chỉ tìm lịch trong 90 ngày tới");
        var slots=calendars.findByStartTimeBetween(date.atStartOfDay(),date.atTime(23,59));
        var ids=(List<?>)ctx.get("clubIds");String sport=ctx.get("sport").toString();
        List<Map<String,Object>> found=new ArrayList<>();
        for(var c:slots) {
            var pitch=c.getPitch();var club=pitch.getClub();String name=norm(pitch.getName());
            if(ids.stream().noneMatch(x->Long.parseLong(x.toString())==club.getId())) continue;
            boolean match=sport.equals("Badminton") ? name.matches(".*(cau long|c[.]long|clong|badminton|cl\\d).*" ) : sport.equals("Pickleball") ? name.contains("pickle") : name.matches(".*(bong da|football|soccer|san 5|san 7).*" );
            if(!match) continue;
            var time=c.getStartTime().toLocalTime();
            if(ctx.containsKey("time") && !time.equals(LocalTime.parse(ctx.get("time").toString()))) continue;
            if(!ctx.containsKey("time") && (time.isBefore(LocalTime.parse(ctx.get("windowStart").toString())) || c.getStartTime().plusMinutes(minutes).toLocalTime().isAfter(LocalTime.parse(ctx.get("windowEnd").toString())))) continue;
            if(ctx.containsKey("endTime") && c.getStartTime().plusMinutes(minutes).toLocalTime().isAfter(LocalTime.parse(ctx.get("endTime").toString()))) continue;
            List<Long> selected=new ArrayList<>();
            for(int i=0;i<minutes/60;i++) {var at=c.getStartTime().plusMinutes(i*60);var next=slots.stream().filter(x->x.getPitch().getId()==pitch.getId() && x.getStartTime().equals(at)).findFirst();if(next.isPresent())selected.add(next.get().getId());}
            if(selected.size()!=minutes/60) continue;
            try {
                long total=booking.total(booking.validate(selected,club.getId(),true));
                if(ctx.containsKey("budget")) {double budget=((Number)ctx.get("budget")).doubleValue();if("hour".equals(ctx.get("budgetUnit"))) budget*=minutes/60.0;if(total>budget)continue;}
                Map<String,Object> o=new LinkedHashMap<>();o.put("id",UUID.randomUUID().toString());o.put("clubId",club.getId());o.put("clubName",club.getName());o.put("pitchId",pitch.getId());o.put("pitchName",pitch.getName());o.put("date",date.toString());o.put("startTime",time.toString());o.put("endTime",c.getStartTime().plusMinutes(minutes).toLocalTime().toString());o.put("durationMinutes",minutes);o.put("amount",total);o.put("calendarIds",selected);o.put("reason","Đúng môn, địa điểm, giờ và thời lượng; giá từ lịch server.");found.add(o);
            } catch(BadRequestException ignored) { }
        }
        // Rule ranking, not learned ranking: required constraints first, then price and start time.
        return found.stream().sorted(Comparator.<Map<String,Object>>comparingLong(o->((Number)o.get("amount")).longValue()).thenComparing(o->o.get("startTime").toString())).limit(5).toList();
    }
    private Map<String,Object> select(ChatSession s,Map<String,Object> ctx,List<Map<String,Object>> options,String id,boolean confirm) {
        var option=options.stream().filter(o->id.equals(o.get("id"))).findFirst().orElseThrow(() -> new BadRequestException("Phương án không còn trong danh sách hiện tại"));
        List<Long> ids=((List<?>)option.get("calendarIds")).stream().map(x->Long.valueOf(x.toString())).toList();
        try {long price=booking.total(booking.validate(ids,((Number)option.get("clubId")).longValue(),true));
            if(price!=((Number)option.get("amount")).longValue()) throw new BadRequestException("Giá thay đổi");}
        catch(BadRequestException e){s.setSelectedId(null);return reply(s,ctx,List.of(),"Lịch hoặc giá đã thay đổi. Vui lòng tìm lại.","STALE",null);}
        s.setSelectedId(id);
        return reply(s,ctx,options,confirm?"Đã kiểm tra lại. Bạn có thể sang trang thanh toán; sân chưa được đặt.":"Bạn đã chọn "+option.get("pitchName")+". Hãy xác nhận để chuyển sang thanh toán.",confirm?"READY_TO_CHECKOUT":"SELECTED",confirm?option:null);
    }
    private Map<String,Object> reply(ChatSession s,Map<String,Object> ctx,List<Map<String,Object>> opts,String text,String state,Object checkout) {
        s.setContextJson(write(ctx));s.setOptionsJson(write(opts));sessions.save(s);
        Map<String,Object> r=new LinkedHashMap<>();r.put("conversationId",s.getId());r.put("reply",text);r.put("state",state);r.put("slots",ctx);r.put("options",opts);r.put("checkout",checkout);return r;
    }
}
