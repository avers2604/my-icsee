package myicsee.app.camera;

import java.time.*;
import java.time.format.*;
import java.util.*;
import org.json.*;

/** Camera-local recording metadata; no filesystem access, download or deletion. */
final class DvripArchiveCatalog {
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    static String wireTime(LocalDateTime value){return value.format(TIME);}
    static LocalDateTime cameraTime(String value){
        try{
            if(value.length()==19&&value.endsWith(" 24:00:00"))return LocalDate.parse(value.substring(0,10)).plusDays(1).atStartOfDay();
            return LocalDateTime.parse(value,TIME);
        }catch(DateTimeException e){return null;}
    }
    static Long bytes(Object raw){
        if(!(raw instanceof String)&&!(raw instanceof Integer)&&!(raw instanceof Long))return null;
        String s=raw.toString().trim();
        try{
            long kb=s.startsWith("0x")||s.startsWith("0X")?Long.parseLong(s.substring(2),16):Long.parseLong(s);
            return kb<0||kb>Long.MAX_VALUE/1024?null:kb*1024;
        }catch(NumberFormatException e){return null;}
    }
    static final class Entry {
        final String name,codec;
        final LocalDateTime begin,end;
        final Long bytes;
        Entry(String name,String codec,LocalDateTime begin,LocalDateTime end,Long bytes){
            this.name=name;this.codec=codec;this.begin=begin;this.end=end;this.bytes=bytes;
        }
    }
    private final LocalDate day;
    private final Map<List<Object>,Entry> entries=new LinkedHashMap<>();
    private boolean partial;
    private int pages;
    DvripArchiveCatalog(LocalDate day){this.day=Objects.requireNonNull(day);}
    void incomplete(){partial=true;}
    void accept(JSONObject reply,LocalDate queried,String codec){
        pages++;
        int ret=reply.optInt("Ret",-1);
        if(ret==109||ret==119)return;
        if(ret!=100&&ret!=110&&ret!=111){partial=true;return;}
        JSONArray list=reply.optJSONArray("OPFileQuery");
        if(list==null)list=reply.optJSONArray("FileList");
        if(list==null){partial=true;return;}
        if(ret==111||list.length()>=64)partial=true;
        for(int i=0;i<Math.min(list.length(),256);i++){
            JSONObject row=list.optJSONObject(i);
            if(row==null){partial=true;continue;}
            Object name=row.opt("FileName"),start=row.opt("BeginTime"),finish=row.opt("EndTime");
            if(!(name instanceof String)||!(start instanceof String)||!(finish instanceof String)){partial=true;continue;}
            String path=(String)name;
            LocalDateTime begin=cameraTime((String)start),end=cameraTime((String)finish);
            if(path.isBlank()||path.length()>4096||path.chars().anyMatch(Character::isISOControl)||
                Arrays.asList(path.replace('\\','/').split("/")).contains("..")||begin==null||end==null||
                !end.isAfter(begin)||Duration.between(begin,end).getSeconds()>172800){partial=true;continue;}
            if(!begin.isBefore(queried.plusDays(1).atStartOfDay())||!end.isAfter(queried.atStartOfDay())){partial=true;continue;}
            if(!begin.isBefore(day.plusDays(1).atStartOfDay())||!end.isAfter(day.atStartOfDay()))continue;
            List<Object> identity=Arrays.asList(path,begin,end);
            if(entries.containsKey(identity))continue;
            if(entries.size()>=256){partial=true;break;}
            entries.put(identity,new Entry(path,codec,begin,end,bytes(row.opt("FileLength"))));
        }
    }
    boolean partial(){return partial||pages!=4;}
    List<Entry> entries(){
        List<Entry> result=new ArrayList<>(entries.values());
        result.sort(Comparator.comparing((Entry e)->e.begin).thenComparing(e->e.end));
        return Collections.unmodifiableList(result);
    }
}
