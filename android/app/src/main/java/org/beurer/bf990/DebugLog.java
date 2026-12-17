package org.beurer.bf990;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Small technical log kept in a file, so a failed Bluetooth session can be shared afterwards. */
final class DebugLog {
    private static final long MAX_BYTES=256*1024;
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static File file;

    private DebugLog(){}

    static synchronized void init(Context context){
        if(file==null)file=new File(context.getFilesDir(),"debug-log.txt");
    }

    static synchronized void add(String line){
        android.util.Log.i("BF990",line);
        if(file==null)return;
        try{
            if(file.length()>MAX_BYTES){
                String old=read();
                String keep=old.substring(old.length()/2);
                try(FileWriter w=new FileWriter(file,false)){w.write("[...]\n");w.write(keep);}
            }
            try(FileWriter w=new FileWriter(file,true)){
                w.write(LocalDateTime.now().format(TIME));
                w.write("  ");
                w.write(line);
                w.write("\n");
            }
        }catch(IOException ignored){}
    }

    static synchronized String read(){
        if(file==null||!file.exists())return "";
        try{return new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);}catch(IOException e){return "";}
    }

    /** The last lines of the log, for display on screen. */
    static String tail(int lines){
        String all=read();
        if(all.isEmpty())return "";
        String[] parts=all.split("\n");
        StringBuilder out=new StringBuilder();
        for(int i=Math.max(0,parts.length-lines);i<parts.length;i++){out.append(parts[i]).append('\n');}
        return out.toString();
    }

    static synchronized void clear(){
        if(file!=null&&file.exists())file.delete();
    }

    static String hex(byte[] value){
        if(value==null)return "null";
        StringBuilder out=new StringBuilder();
        for(byte b:value){if(out.length()>0)out.append(' ');out.append(String.format(Locale.ROOT,"%02X",b&255));}
        return out.toString();
    }

    static String masked(String characteristic,byte[] value){
        if(value!=null&&characteristic.equalsIgnoreCase("2a9f")&&value.length>=3){
            byte[] head=java.util.Arrays.copyOf(value,value.length-2);
            return hex(head)+" ** **";
        }
        return hex(value);
    }

    static String shortId(java.util.UUID uuid){
        String s=uuid.toString();
        return s.startsWith("0000")?s.substring(4,8).toUpperCase(Locale.ROOT):s;
    }
}
