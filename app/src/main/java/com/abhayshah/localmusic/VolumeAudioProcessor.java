package com.abhayshah.localmusic;
import androidx.media3.common.C;
import androidx.media3.common.audio.*;
import java.nio.*;
import java.util.function.BooleanSupplier;

@androidx.media3.common.util.UnstableApi
final class VolumeAudioProcessor extends BaseAudioProcessor {
    private final BooleanSupplier enabled;private VolumeEnvelope envelope;private short[] frame, samples;private byte[] partial;private int partialCount;
    private volatile boolean newTrack=true;
    private int envelopeRate,envelopeChannels;
    VolumeAudioProcessor(BooleanSupplier enabled){this.enabled=enabled;}
    void onTrackChanged(){newTrack=true;}
    @Override protected AudioFormat onConfigure(AudioFormat format)throws UnhandledAudioFormatException{
        if(format.encoding!=C.ENCODING_PCM_16BIT)throw new UnhandledAudioFormatException(format);
        return format;
    }
    @Override protected void onFlush(){partialCount=0;if(inputAudioFormat.sampleRate<=0||inputAudioFormat.channelCount<=0){frame=new short[0];partial=new byte[0];samples=new short[0];return;}frame=new short[inputAudioFormat.channelCount];partial=new byte[frame.length*2];samples=new short[4096*frame.length];ensureEnvelope();}
    private void ensureEnvelope(){
        if(newTrack||envelope==null||envelopeRate!=inputAudioFormat.sampleRate||envelopeChannels!=inputAudioFormat.channelCount){
            envelope=new VolumeEnvelope(inputAudioFormat.sampleRate,inputAudioFormat.channelCount);
            envelopeRate=inputAudioFormat.sampleRate;envelopeChannels=inputAudioFormat.channelCount;newTrack=false;
        }
    }
    @Override public void queueInput(ByteBuffer input){
        int frameBytes=partial.length;if(frameBytes==0){input.position(input.limit());return;}
        ensureEnvelope();ByteBuffer output=replaceOutputBuffer(((partialCount+input.remaining())/frameBytes)*frameBytes).order(ByteOrder.nativeOrder());boolean level=enabled.getAsBoolean();int sampleCount=0;
        while(input.hasRemaining()){
            partial[partialCount++]=input.get();if(partialCount<frameBytes)continue;
            for(int i=0;i<frame.length;i++)samples[sampleCount++]=(short)((partial[i*2]&255)|(partial[i*2+1]<<8));
            partialCount=0;
            if(sampleCount==samples.length){write(output,sampleCount,level);sampleCount=0;}
        }
        if(sampleCount>0)write(output,sampleCount,level);
        output.flip();
    }
    private void write(ByteBuffer output,int count,boolean level){
        if(level)envelope.process(samples,count);
        for(int i=0;i<count;i++)output.putShort(samples[i]);
    }
}
