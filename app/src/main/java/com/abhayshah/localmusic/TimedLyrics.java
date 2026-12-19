package com.abhayshah.localmusic;

import java.util.*;
import java.util.regex.*;

/**
 * One line of synced lyrics. Providers only time whole lines, so word starts are either read from
 * enhanced-LRC tags (&lt;mm:ss.xx&gt;) when the file has them, or estimated from the line's length and
 * the gap before the next line.
 */
final class TimedLyrics {
    final long timeMs;final String text;
    /** Start time of each word, in the same order as wordRanges. */
    long[] wordStarts=new long[0];
    /** [start,end) character offsets of each whitespace-separated word in text. */
    int[][] wordRanges=new int[0][];
    private long[] explicitStarts;
    TimedLyrics(long timeMs,String text){this.timeMs=timeMs;this.text=text;wordRanges=ranges(text);}
    private static final Pattern TIME=Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern WORD_TAG=Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>");
    static List<TimedLyrics> parse(String raw){
        List<TimedLyrics> result=new ArrayList<>();if(raw==null)return result;
        long offset=0;Matcher adjustment=Pattern.compile("(?im)\\[offset:([+-]?\\d{1,7})]").matcher(raw);if(adjustment.find())offset=Long.parseLong(adjustment.group(1));
        for(String line:raw.split("\\r?\\n")){
            Matcher matcher=TIME.matcher(line);List<Long> times=new ArrayList<>();int end=0;
            while(matcher.find()){int second=Integer.parseInt(matcher.group(2));if(second>=60)continue;String fraction=matcher.group(3);long ms=fraction==null?0:Long.parseLong((fraction+"00").substring(0,3));times.add(Math.max(0,Integer.parseInt(matcher.group(1))*60000L+second*1000L+ms-offset));end=matcher.end();}
            if(times.isEmpty())continue;
            String body=line.substring(end);
            for(long time:times){
                TimedLyrics entry=withWordTags(time,body,offset);
                result.add(entry);
            }
        }
        result.sort(Comparator.comparingLong(line->line.timeMs));
        for(int i=0;i<result.size();i++)result.get(i).finish(i+1<result.size()?result.get(i+1).timeMs:result.get(i).timeMs+6000);
        return result;
    }
    /** Index of the last line that has started at this position, or -1 before the first line. */
    static int active(List<TimedLyrics> lines,long position){
        int low=0,high=lines.size()-1,result=-1;while(low<=high){int mid=(low+high)>>>1;if(lines.get(mid).timeMs<=position){result=mid;low=mid+1;}else high=mid-1;}return result;
    }
    /** Index of the word being sung at this position, or -1 before the first word. */
    int activeWord(long position){
        int result=-1;for(int i=0;i<wordStarts.length;i++)if(wordStarts[i]<=position)result=i;return result;
    }
    private static TimedLyrics withWordTags(long lineTime,String body,long offset){
        Matcher tags=WORD_TAG.matcher(body);
        if(!tags.find())return new TimedLyrics(lineTime,body.trim());
        tags.reset();StringBuilder clean=new StringBuilder();List<int[]> positions=new ArrayList<>();List<Long> starts=new ArrayList<>();int last=0;
        while(tags.find()){
            clean.append(body,last,tags.start());last=tags.end();
            int second=Integer.parseInt(tags.group(2));if(second>=60)continue;
            String fraction=tags.group(3);long ms=fraction==null?0:Long.parseLong((fraction+"00").substring(0,3));
            positions.add(new int[]{clean.length()});starts.add(Math.max(0,Integer.parseInt(tags.group(1))*60000L+second*1000L+ms-offset));
        }
        clean.append(body.substring(last));
        String raw=clean.toString(),text=raw.trim();int lead=0;while(lead<raw.length()&&Character.isWhitespace(raw.charAt(lead)))lead++;
        TimedLyrics entry=new TimedLyrics(lineTime,text);
        int[][] words=entry.wordRanges;long[] explicit=new long[words.length];boolean complete=words.length>0;
        for(int w=0;w<words.length&&complete;w++){
            int at=words[w][0]+lead;long found=-1;
            for(int t=0;t<positions.size();t++)if(positions.get(t)[0]<=at)found=starts.get(t);
            if(found<0)complete=false;else explicit[w]=found;
        }
        if(complete)entry.explicitStarts=explicit;
        return entry;
    }
    private void finish(long nextMs){
        int n=wordRanges.length;wordStarts=new long[n];if(n==0)return;
        if(explicitStarts!=null&&explicitStarts.length==n){wordStarts=explicitStarts;return;}
        long gap=Math.max(400,nextMs-timeMs);double total=0;int letters=0;double[] weight=new double[n];
        for(int i=0;i<n;i++){int length=wordRanges[i][1]-wordRanges[i][0];weight[i]=length+2;total+=weight[i];letters+=length;}
        // People sing roughly 7 letters a second, so a short line in a long gap finishes early instead of crawling.
        long sung=Math.min((long)(gap*0.92),letters*140L+n*160L);double passed=0;
        for(int i=0;i<n;i++){wordStarts[i]=timeMs+Math.round(sung*passed/total);passed+=weight[i];}
    }
    static int[][] ranges(String text){
        List<int[]> found=new ArrayList<>();Matcher word=Pattern.compile("\\S+").matcher(text);while(word.find())found.add(new int[]{word.start(),word.end()});
        return found.toArray(new int[0][]);
    }
}
