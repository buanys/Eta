package display.core;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.Os;
import android.system.StructTimeval;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Filesystem-namespace Unix stream server built on libcore's LocalSocketImpl.
 * Public LocalServerSocket only exposes the abstract namespace, while the module
 * contract requires a 0600 socket inside the 0700 private run directory.
 */
final class LocalUnixServer implements AutoCloseable {
    private final Object impl;
    private final Constructor<?> implCtor;
    private final Method acceptImpl;
    private final Method getInputStream;
    private final Method getOutputStream;
    private final Method getFileDescriptor;
    private final Method getPeerCredentials;
    private final Method closeImpl;

    LocalUnixServer(File socketFile) throws Exception {
        Class<?> implClass = Class.forName("android.net.LocalSocketImpl");
        implCtor = implClass.getDeclaredConstructor();
        implCtor.setAccessible(true);
        acceptImpl = implClass.getDeclaredMethod("accept", implClass);
        acceptImpl.setAccessible(true);
        getInputStream = implClass.getDeclaredMethod("getInputStream");
        getInputStream.setAccessible(true);
        getOutputStream = implClass.getDeclaredMethod("getOutputStream");
        getOutputStream.setAccessible(true);
        getFileDescriptor = implClass.getDeclaredMethod("getFileDescriptor");
        getFileDescriptor.setAccessible(true);
        getPeerCredentials = implClass.getDeclaredMethod("getPeerCredentials");
        getPeerCredentials.setAccessible(true);
        closeImpl = implClass.getDeclaredMethod("close");
        closeImpl.setAccessible(true);

        Method create = implClass.getDeclaredMethod("create", int.class);
        create.setAccessible(true);
        Method bind = implClass.getDeclaredMethod("bind", LocalSocketAddress.class);
        bind.setAccessible(true);
        Method listen = implClass.getDeclaredMethod("listen", int.class);
        listen.setAccessible(true);

        impl = implCtor.newInstance();
        create.invoke(impl, LocalSocket.SOCKET_STREAM);
        bind.invoke(impl, new LocalSocketAddress(socketFile.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
        listen.invoke(impl, 4);
    }

    Client accept() throws Exception {
        Object clientImpl = implCtor.newInstance();
        acceptImpl.invoke(impl, clientImpl);
        FileDescriptor fd = (FileDescriptor) getFileDescriptor.invoke(clientImpl);
        if (fd != null) {
            try {
                Os.setsockoptTimeval(fd, android.system.OsConstants.SOL_SOCKET,
                    android.system.OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(3000L));
                Os.setsockoptTimeval(fd, android.system.OsConstants.SOL_SOCKET,
                    android.system.OsConstants.SO_SNDTIMEO, StructTimeval.fromMillis(3000L));
            } catch (Throwable ignored) {
            }
        }
        return new Client(clientImpl);
    }

    final class Client implements AutoCloseable {
        private final Object clientImpl;

        Client(Object clientImpl) {
            this.clientImpl = clientImpl;
        }

        int peerUid() {
            try {
                Object credentials = getPeerCredentials.invoke(clientImpl);
                if (credentials instanceof android.net.Credentials) {
                    return ((android.net.Credentials) credentials).getUid();
                }
            } catch (Throwable ignored) {
            }
            return -1;
        }

        InputStream inputStream() throws Exception {
            return (InputStream) getInputStream.invoke(clientImpl);
        }

        OutputStream outputStream() throws Exception {
            return (OutputStream) getOutputStream.invoke(clientImpl);
        }

        @Override
        public void close() {
            try {
                closeImpl.invoke(clientImpl);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void close() {
        try {
            closeImpl.invoke(impl);
        } catch (Throwable ignored) {
        }
    }
}
