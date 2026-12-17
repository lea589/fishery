package cn.fishery.modules.knowledge;

import java.util.*;
import java.util.regex.*;

final class LegalSplitter {
    record Block(String path,String content,int paragraph,int offset,List<String> children){}
    private static final Pattern HEADER=Pattern.compile("^(第[零〇一二三四五六七八九十百千万0-9]+([章节条]))");
    static List<Block> split(String markdown){
        List<Block> result=new ArrayList<>();
        String chapter="",section="",path="正文";
        var current=new StringBuilder();
        int paragraph=0,start=0,offset=0,position=0;
        for(String raw:markdown.split("\\R")){
            String line=raw.strip().replaceFirst("^#{1,6}\\s+","").replace("**","").strip();
            if(line.isEmpty()||line.matches("!\\[.*?]\\(.*\\)")||line.matches("[-—]?\\s*\\d+\\s*[-—]?"))continue;
            paragraph++;
            var header=HEADER.matcher(line);
            boolean found=header.find();
            if(found||current.length()+line.length()>12000){
                if(!current.isEmpty())result.add(block(path,current.toString(),start,offset));
                current.setLength(0);
                if(found){
                    String label=header.group(1);
                    switch(header.group(2)){
                        case "章"->{chapter=label+" ";section="";continue;}
                        case "节"->{section=label+" ";continue;}
                        default->path=chapter+section+label;
                    }
                }
            }
            if(line.length()>12000||position+line.length()>1_000_000)throw new IllegalArgumentException("文本超限");
            if(current.isEmpty()){start=paragraph;offset=position;}else current.append('\n');
            current.append(line);
            position+=line.length()+1;
        }
        if(!current.isEmpty())result.add(block(path,current.toString(),start,offset));
        int count=result.stream().mapToInt(b->b.children.size()).sum();
        if(count==0||count>8000)throw new IllegalArgumentException("无有效条文或分块超限");
        return result;
    }
    private static Block block(String path,String text,int paragraph,int offset){
        var children=new ArrayList<String>();
        for(String part:text.split("\\n|(?=（[一二三四五六七八九十百0-9]+）)")){
            for(int i=0;i<part.length();){
                int end=Math.min(i+480,part.length());
                if(end<part.length()){
                    int stop=Math.max(part.lastIndexOf('。',end-1),part.lastIndexOf('；',end-1));
                    if(stop>i+100)end=stop+1;
                    if(Character.isHighSurrogate(part.charAt(end-1)))end--;
                }
                String chunk=part.substring(i,end).strip();
                if(!chunk.isBlank())children.add(chunk);
                i=end;
            }
        }
        return new Block(path,text,paragraph,offset,children);
    }
}
