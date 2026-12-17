package org.beurer.bf990;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.UUID;

/**
 * Creates a new scale user (User Data Service opcode 01), authorizes it (opcode 02),
 * then writes and reads back birth date, sex and height and increments the profile revision.
 * With an existing index it skips the creation and only completes the profile.
 * The creation is never repeated automatically: the index is handed to the listener as soon as it arrives.
 */
@SuppressLint("MissingPermission")
final class UserRegistrar {
    interface Listener {
        void status(String message);
        /** Called once the scale assigned an index. Must persist it and return true. */
        boolean registered(int index);
        void finished(int index);
        void failed(String message);
    }

    private static final UUID CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static UUID id(String s){return UUID.fromString("0000"+s+"-0000-1000-8000-00805f9b34fb");}

    private final Context context;
    private final Listener listener;
    private final int code, height;
    private final LocalDate birthday;
    private final boolean female;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayDeque<Runnable> queue=new ArrayDeque<>();
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private boolean scanning, closed;
    private String stage="";
    private int index;
    private int expectedOpcode;
    private long revision=-1;
    private Runnable timeout;
    private BroadcastReceiver bondReceiver;

    UserRegistrar(Context context,Listener listener,int code,LocalDate birthday,boolean female,int height,int existingIndex){
        this.context=context; this.listener=listener; this.code=code; this.birthday=birthday; this.female=female; this.height=height; this.index=existingIndex;
    }

    void start(){
        BluetoothManager manager=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null||!adapter.isEnabled()){fail(context.getString(R.string.ble_00));return;}
        scanner=adapter.getBluetoothLeScanner();
        if(scanner==null){fail(context.getString(R.string.ble_01));return;}
        DebugLog.add("registration: start, "+(index>0?"completing profile "+index:"new user"));
        listener.status(context.getString(R.string.ble_02));
        scanning=true;
        arm("scan",20000);
        scanner.startScan(scan);
    }

    void close(){
        if(closed)return;
        closed=true;
        handler.removeCallbacksAndMessages(null);
        if(scanning&&scanner!=null){try{scanner.stopScan(scan);}catch(RuntimeException ignored){}}
        scanning=false;
        unregisterBond();
        if(gatt!=null){gatt.disconnect();gatt.close();gatt=null;}
    }

    private void fail(String reason){
        if(closed)return;
        DebugLog.add("registration failed at '"+stage+"': "+reason);
        close();
        listener.failed(reason);
    }

    private void arm(String name,long millis){
        stage=name;
        if(timeout!=null)handler.removeCallbacks(timeout);
        final String current=name;
        timeout=()->fail(context.getString(R.string.reg_timeout,current));
        handler.postDelayed(timeout,millis);
    }

    private void disarm(){if(timeout!=null)handler.removeCallbacks(timeout);timeout=null;}

    private void add(String name,long millis,Runnable task){queue.add(()->{arm(name,millis);task.run();});}

    private void next(){
        if(closed)return;
        Runnable task=queue.poll();
        if(task!=null)task.run();
    }

    private void done(){disarm();next();}

    private final ScanCallback scan=new ScanCallback(){
        @Override public void onScanResult(int type,ScanResult result){
            BluetoothDevice device=result.getDevice();
            String name=device.getName();
            if(name==null&&result.getScanRecord()!=null)name=result.getScanRecord().getDeviceName();
            if(!"BF990".equalsIgnoreCase(name)||!scanning)return;
            scanner.stopScan(this);
            scanning=false;
            DebugLog.add("registration: found "+device.getAddress()+", bond state "+device.getBondState());
            if(device.getBondState()==BluetoothDevice.BOND_NONE)startBond(device);
            else connect(device);
        }
        @Override public void onScanFailed(int result){fail(context.getString(R.string.ble_05)+result+context.getString(R.string.ble_06));}
    };

    private void connect(BluetoothDevice device){
        if(closed)return;
        listener.status(context.getString(R.string.ble_04));
        arm("connect",30000);
        gatt=device.connectGatt(context,false,callbacks,BluetoothDevice.TRANSPORT_LE);
    }

    /** The scale only keeps paired connections and may show a PIN: pair first, then connect whatever the outcome. */
    private void startBond(final BluetoothDevice device){
        listener.status(context.getString(R.string.reg_pairing));
        arm("pairing",120000);
        bondReceiver=new BroadcastReceiver(){
            @SuppressWarnings("deprecation")
            @Override public void onReceive(Context c,Intent intent){
                BluetoothDevice changed=intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if(changed==null||!device.getAddress().equals(changed.getAddress()))return;
                int state=intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,BluetoothDevice.ERROR);
                DebugLog.add("registration: bond state "+state);
                if(state==BluetoothDevice.BOND_BONDED||state==BluetoothDevice.BOND_NONE){
                    unregisterBond();
                    handler.postDelayed(()->connect(device),1000);
                }
            }
        };
        IntentFilter filter=new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if(Build.VERSION.SDK_INT>=33)context.registerReceiver(bondReceiver,filter,Context.RECEIVER_EXPORTED);
        else context.registerReceiver(bondReceiver,filter);
        if(!device.createBond()){
            DebugLog.add("registration: pairing not started, connecting anyway");
            unregisterBond();
            connect(device);
        }
    }

    private void unregisterBond(){
        if(bondReceiver==null)return;
        try{context.unregisterReceiver(bondReceiver);}catch(IllegalArgumentException ignored){}
        bondReceiver=null;
    }

    private BluetoothGattCharacteristic chr(String service,String characteristic){
        BluetoothGattService s=gatt==null?null:gatt.getService(id(service));
        return s==null?null:s.getCharacteristic(id(characteristic));
    }

    private void read(String service,String characteristic){
        BluetoothGattCharacteristic c=chr(service,characteristic);
        DebugLog.add("registration: read "+characteristic);
        if(c==null||!gatt.readCharacteristic(c))fail(context.getString(R.string.ble_09)+service+"/"+characteristic+context.getString(R.string.ble_10));
    }

    private void write(String service,String characteristic,byte[] value){
        BluetoothGattCharacteristic c=chr(service,characteristic);
        if(c==null){fail(context.getString(R.string.ble_14)+service+"/"+characteristic+".");return;}
        boolean withResponse=(c.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0;
        c.setWriteType(withResponse?BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        c.setValue(value);
        DebugLog.add("registration: write "+characteristic+" "+DebugLog.masked(characteristic,value)+(withResponse?"":" (no response)"));
        if(!gatt.writeCharacteristic(c))fail(context.getString(R.string.ble_15)+service+"/"+characteristic+".");
    }

    private void subscribeControlPoint(){
        BluetoothGattCharacteristic c=chr("181c","2a9f");
        if(c==null){fail(context.getString(R.string.ble_11)+"181c/2a9f");return;}
        BluetoothGattDescriptor d=c.getDescriptor(CCCD);
        if(d==null||!gatt.setCharacteristicNotification(c,true)){fail(context.getString(R.string.ble_12)+"181c/2a9f");return;}
        d.setValue(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
        DebugLog.add("registration: subscribe 2A9F");
        if(!gatt.writeDescriptor(d))fail(context.getString(R.string.ble_13)+"2a9f");
    }

    private void begin(){
        add("model",15000,()->read("180a","2a24"));
        // Pairing may start here; leave time to type the PIN shown on the scale.
        add("subscribe",90000,this::subscribeControlPoint);
        if(index>0){
            addConsentAndProfile();
        }else{
            add("register",90000,()->{expectedOpcode=1;write("181c","2a9f",new byte[]{1,(byte)code,(byte)(code>>8)});});
        }
        next();
    }

    private void addConsentAndProfile(){
        add("consent",60000,()->{expectedOpcode=2;write("181c","2a9f",new byte[]{2,(byte)index,(byte)code,(byte)(code>>8)});});
        int year=birthday.getYear();
        final byte[] birth={(byte)year,(byte)(year>>8),(byte)birthday.getMonthValue(),(byte)birthday.getDayOfMonth()};
        final byte[] sex={(byte)(female?1:0)};
        final byte[] size={(byte)height,(byte)(height>>8)};
        add("birth date",15000,()->write("181c","2a85",birth));
        add("birth date check",15000,()->read("181c","2a85"));
        add("sex",15000,()->write("181c","2a8c",sex));
        add("sex check",15000,()->read("181c","2a8c"));
        add("height",15000,()->write("181c","2a8e",size));
        add("height check",15000,()->read("181c","2a8e"));
        add("revision",15000,()->read("181c","2a99"));
    }

    private void onControlPoint(byte[] value){
        DebugLog.add("registration: 2A9F <- "+DebugLog.hex(value));
        if(value.length<3||(value[0]&255)!=0x20)return;
        int opcode=value[1]&255, result=value[2]&255;
        if(opcode!=expectedOpcode)return;
        expectedOpcode=0;
        if(result!=1){
            fail(context.getString(opcode==1?R.string.reg_refused:R.string.reg_consent_failed,result));
            return;
        }
        if(opcode==1){
            if(value.length<4){fail(context.getString(R.string.reg_refused,result));return;}
            index=value[3]&255;
            DebugLog.add("registration: scale assigned index "+index);
            if(!listener.registered(index)){fail(context.getString(R.string.reg_save_failed));return;}
            listener.status(context.getString(R.string.reg_created,index));
            addConsentAndProfile();
        }else{
            listener.status(context.getString(R.string.reg_writing));
        }
        done();
    }

    private void verify(byte[] actual,byte[] expected,String what){
        if(!Arrays.equals(actual,expected)){
            fail(context.getString(R.string.reg_verify_failed,what));
            return;
        }
        done();
    }

    private void onRead(UUID u,byte[] value){
        DebugLog.add("registration: "+DebugLog.shortId(u)+" = "+DebugLog.hex(value));
        if(u.equals(id("2a24"))){
            if(!new String(value,java.nio.charset.StandardCharsets.UTF_8).replace("\u0000","").equals("BF990")){fail(context.getString(R.string.ble_48));return;}
            done();
        }else if(u.equals(id("2a85"))){
            int year=birthday.getYear();
            verify(value,new byte[]{(byte)year,(byte)(year>>8),(byte)birthday.getMonthValue(),(byte)birthday.getDayOfMonth()},"birth date");
        }else if(u.equals(id("2a8c"))){
            verify(value,new byte[]{(byte)(female?1:0)},"sex");
        }else if(u.equals(id("2a8e"))){
            verify(value,new byte[]{(byte)height,(byte)(height>>8)},"height");
        }else if(u.equals(id("2a99"))){
            if(value.length!=4){fail(context.getString(R.string.revision_invalid));return;}
            long current=((long)value[0]&255)|(((long)value[1]&255)<<8)|(((long)value[2]&255)<<16)|(((long)value[3]&255)<<24);
            if(stage.equals("revision")){
                revision=current>=0xfffffffeL?0:current+1;
                final long target=revision;
                final byte[] bytes={(byte)target,(byte)(target>>8),(byte)(target>>16),(byte)(target>>24)};
                add("revision write",15000,()->write("181c","2a99",bytes));
                add("revision check",15000,()->read("181c","2a99"));
                done();
            }else if(current==revision){
                disarm();
                int assigned=index;
                DebugLog.add("registration: profile "+assigned+" complete");
                close();
                listener.finished(assigned);
            }else{
                fail(context.getString(R.string.revision_mismatch));
            }
        }else{
            done();
        }
    }

    private final BluetoothGattCallback callbacks=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
            handler.post(()->{
                if(closed)return;
                DebugLog.add("registration: connection status "+status+", state "+state);
                if(status!=0||state==BluetoothProfile.STATE_DISCONNECTED){fail(context.getString(R.string.ble_36)+status+context.getString(R.string.ble_37));return;}
                if(state==BluetoothProfile.STATE_CONNECTED){
                    listener.status(context.getString(R.string.ble_38));
                    arm("services",20000);
                    if(!g.discoverServices())fail(context.getString(R.string.ble_39));
                }
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){
            handler.post(()->{
                if(closed)return;
                if(status!=0){fail(context.getString(R.string.ble_41)+status+").");return;}
                disarm();
                begin();
            });
        }
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){
            handler.post(()->{
                if(closed)return;
                if(status!=0){fail(context.getString(R.string.ble_42)+stage+context.getString(R.string.ble_43)+status+").");return;}
                done();
            });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
            handler.post(()->{
                if(closed)return;
                if(status!=0){fail(context.getString(R.string.ble_44)+stage+context.getString(R.string.ble_43)+status+").");return;}
                // Control point writes complete with their indication, not with the write callback.
                if(c.getUuid().equals(id("2a9f")))return;
                done();
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
            byte[] value=c.getValue()==null?new byte[0]:c.getValue().clone();
            handler.post(()->{
                if(closed)return;
                if(status!=0){fail(context.getString(R.string.ble_47)+stage+context.getString(R.string.ble_43)+status+").");return;}
                onRead(c.getUuid(),value);
            });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
            byte[] value=c.getValue()==null?new byte[0]:c.getValue().clone();
            handler.post(()->{
                if(closed)return;
                if(c.getUuid().equals(id("2a9f")))onControlPoint(value);
                else DebugLog.add("registration: "+DebugLog.shortId(c.getUuid())+" <- "+DebugLog.hex(value));
            });
        }
    };
}
