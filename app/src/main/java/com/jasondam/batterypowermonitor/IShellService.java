/*
 * NOTE (v3.8, 02/12/2026): file nay duoc check-in truc tiep thay vi sinh tu
 * IShellService.aidl — vi task compileDebugAidl KHONG chay trong CI cua repo
 * nay (AGP 8.5.2: khong co task aidl trong do thi build, log run #34 khong
 * co bat ky dong aidl nao), nen code Kotlin khong thay interface. File nay la
 * output y het cua aidl build-tools 35.0.0 tu IShellService.aidl (exec = 1,
 * destroy = 16777114 theo javadoc Shizuku.bindUserService). Muon quay lai dung
 * .aidl thi phai bat aidl trong buildFeatures VA XOA file nay de tranh trung class.
 */
/*
 * This file is auto-generated.  DO NOT MODIFY.
 * Using: /home/hatch/tooling/android-sdk/build-tools/35.0.0/aidl --out=/tmp/bpm-aidl-out2 -I/home/hatch/tooling/android-sdk/platforms/android-35 -I/home/hatch/workspace/bpm-v38/app/src/main/aidl /home/hatch/workspace/bpm-v38/app/src/main/aidl/com/jasondam/batterypowermonitor/IShellService.aidl
 */
package com.jasondam.batterypowermonitor;
// v3.8: Shell chạy trong tiến trình UserService của Shizuku (UID shell/root),
// gọi bằng API chính thức Shizuku.bindUserService thay cho reflection
// Shizuku.newProcess (private API, dễ hỏng khi API đổi hoặc bật R8).
//
// "destroy" BẮT BUỘC có mã transaction 16777114 (xem javadoc bindUserService
// trong Shizuku.java): unbind không giết được service, destroy() phải tự
// dọn dẹp rồi gọi System.exit(0).
public interface IShellService extends android.os.IInterface
{
  /** Default implementation for IShellService. */
  public static class Default implements com.jasondam.batterypowermonitor.IShellService
  {
    // Chạy 1 lệnh trên shell thường trực, trả output (đã trim).
    // Trả null khi shell lỗi/chết/timeout — client tự fallback sang reflection.
    // AIDL bắt gán id cho TẤT CẢ method nếu 1 method có id: exec = 1 (mặc định),
    // destroy = 16777114 theo javadoc bindUserService.
    @Override public java.lang.String exec(java.lang.String command, long timeoutMs) throws android.os.RemoteException
    {
      return null;
    }
    @Override public void destroy() throws android.os.RemoteException
    {
    }
    @Override
    public android.os.IBinder asBinder() {
      return null;
    }
  }
  /** Local-side IPC implementation stub class. */
  public static abstract class Stub extends android.os.Binder implements com.jasondam.batterypowermonitor.IShellService
  {
    /** Construct the stub at attach it to the interface. */
    @SuppressWarnings("this-escape")
    public Stub()
    {
      this.attachInterface(this, DESCRIPTOR);
    }
    /**
     * Cast an IBinder object into an com.jasondam.batterypowermonitor.IShellService interface,
     * generating a proxy if needed.
     */
    public static com.jasondam.batterypowermonitor.IShellService asInterface(android.os.IBinder obj)
    {
      if ((obj==null)) {
        return null;
      }
      android.os.IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
      if (((iin!=null)&&(iin instanceof com.jasondam.batterypowermonitor.IShellService))) {
        return ((com.jasondam.batterypowermonitor.IShellService)iin);
      }
      return new com.jasondam.batterypowermonitor.IShellService.Stub.Proxy(obj);
    }
    @Override public android.os.IBinder asBinder()
    {
      return this;
    }
    @Override public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException
    {
      java.lang.String descriptor = DESCRIPTOR;
      if (code >= android.os.IBinder.FIRST_CALL_TRANSACTION && code <= android.os.IBinder.LAST_CALL_TRANSACTION) {
        data.enforceInterface(descriptor);
      }
      if (code == INTERFACE_TRANSACTION) {
        reply.writeString(descriptor);
        return true;
      }
      switch (code)
      {
        case TRANSACTION_exec:
        {
          java.lang.String _arg0;
          _arg0 = data.readString();
          long _arg1;
          _arg1 = data.readLong();
          java.lang.String _result = this.exec(_arg0, _arg1);
          reply.writeNoException();
          reply.writeString(_result);
          break;
        }
        case TRANSACTION_destroy:
        {
          this.destroy();
          reply.writeNoException();
          break;
        }
        default:
        {
          return super.onTransact(code, data, reply, flags);
        }
      }
      return true;
    }
    private static class Proxy implements com.jasondam.batterypowermonitor.IShellService
    {
      private android.os.IBinder mRemote;
      Proxy(android.os.IBinder remote)
      {
        mRemote = remote;
      }
      @Override public android.os.IBinder asBinder()
      {
        return mRemote;
      }
      public java.lang.String getInterfaceDescriptor()
      {
        return DESCRIPTOR;
      }
      // Chạy 1 lệnh trên shell thường trực, trả output (đã trim).
      // Trả null khi shell lỗi/chết/timeout — client tự fallback sang reflection.
      // AIDL bắt gán id cho TẤT CẢ method nếu 1 method có id: exec = 1 (mặc định),
      // destroy = 16777114 theo javadoc bindUserService.
      @Override public java.lang.String exec(java.lang.String command, long timeoutMs) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(command);
          _data.writeLong(timeoutMs);
          boolean _status = mRemote.transact(Stub.TRANSACTION_exec, _data, _reply, 0);
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public void destroy() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_destroy, _data, _reply, 0);
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
    }
    static final int TRANSACTION_exec = (android.os.IBinder.FIRST_CALL_TRANSACTION + 1);
    static final int TRANSACTION_destroy = (android.os.IBinder.FIRST_CALL_TRANSACTION + 16777114);
  }
  /** @hide */
  public static final java.lang.String DESCRIPTOR = "com.jasondam.batterypowermonitor.IShellService";
  // Chạy 1 lệnh trên shell thường trực, trả output (đã trim).
  // Trả null khi shell lỗi/chết/timeout — client tự fallback sang reflection.
  // AIDL bắt gán id cho TẤT CẢ method nếu 1 method có id: exec = 1 (mặc định),
  // destroy = 16777114 theo javadoc bindUserService.
  public java.lang.String exec(java.lang.String command, long timeoutMs) throws android.os.RemoteException;
  public void destroy() throws android.os.RemoteException;
}
