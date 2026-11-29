package com.redislabs.sa.ot.util;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import redis.clients.jedis.*;
import redis.clients.jedis.providers.PooledConnectionProvider;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import redis.clients.jedis.providers.MultiClusterPooledConnectionProvider;
import redis.clients.jedis.UnifiedJedis;
import redis.clients.jedis.MultiClusterClientConfig.Builder;


public class JedisConnectionHelper {
    final PooledConnectionProvider connectionProvider;//set only one time
    final JedisPooled jedisPooled;//set only one time
    final UnifiedJedis unifiedJedis;//set only one time

    // --fast_mode sizes the pool for this many queries/second, assuming each query takes up to
    // FAST_MODE_ASSUMED_QUERY_MILLIS: 2000/s * 10ms = 20 queries in flight (Little's law)
    static final int FAST_MODE_TARGET_QUERIES_PER_SECOND = 2000;
    static final int FAST_MODE_ASSUMED_QUERY_MILLIS = 10;
    static final int FAST_MODE_MIN_CONNECTIONS = FAST_MODE_TARGET_QUERIES_PER_SECOND * FAST_MODE_ASSUMED_QUERY_MILLIS / 1000;

    // --fast_mode on its own (or followed by true) turns it on, --fast_mode false turns it off
    public static boolean isFastMode(List<String> argList){
        int argIndex = argList.indexOf("--fast_mode");
        return argIndex >= 0 && !(argIndex + 1 < argList.size() && "false".equalsIgnoreCase(argList.get(argIndex + 1)));
    }

    //connection establishment
    public static UnifiedJedis initRedisConnection(String[] args){
        System.out.println("\n\tCREATING ConnectionPool to Redis...");
        boolean isFailover = false;
        JedisConnectionHelperSettings settings = new JedisConnectionHelperSettings();
        JedisConnectionHelperSettings settings2 = null; // in case we are failing over

        ArrayList<String> argList = new ArrayList<>(Arrays.asList(args));
        if (argList.contains("--host")) {
            int argIndex = argList.indexOf("--host");
            settings.setRedisHost(argList.get(argIndex + 1));
        }
        if (argList.contains("--port")) {
            int argIndex = argList.indexOf("--port");
            settings.setRedisPort(Integer.parseInt(argList.get(argIndex + 1)));
        }
        if (argList.contains("--user")) {
            int argIndex = argList.indexOf("--user");
            settings.setUserName(argList.get(argIndex + 1));
        }
        if (argList.contains("--password")) {
            int argIndex = argList.indexOf("--password");
            settings.setPassword(argList.get(argIndex + 1));
            settings.setUsePassword(true);
        }
        if (argList.contains("--usessl")) {
            int argIndex = argList.indexOf("--usessl");
            boolean useSSL = Boolean.parseBoolean(argList.get(argIndex + 1));
            System.out.println("loading custom --usessl == " + useSSL);
            settings.setUseSSL(useSSL);
        }
        // like redis-cli: --insecure skips TLS server certificate verification
        if (argList.contains("--insecure")) {
            System.out.println("loading custom --insecure == true (TLS server certificates will NOT be verified)");
            settings.setInsecure(true);
        }
        if (argList.contains("--cacertpath")) {
            int argIndex = argList.indexOf("--cacertpath");
            String caCertPath = argList.get(argIndex + 1);
            System.out.println("loading custom --cacertpath == " + caCertPath);
            settings.setCaCertPath(caCertPath);
        }
        if (argList.contains("--cacertpassword")) {
            int argIndex = argList.indexOf("--cacertpassword");
            String caCertPassword = argList.get(argIndex + 1);
            System.out.println("loading custom --cacertpassword == " + caCertPassword);
            settings.setCaCertPassword(caCertPassword);
        }
        if (argList.contains("--usercertpath")) {
            int argIndex = argList.indexOf("--usercertpath");
            String userCertPath = argList.get(argIndex + 1);
            System.out.println("loading custom --usercertpath == " + userCertPath);
            settings.setUserCertPath(userCertPath);
        }
        if (argList.contains("--usercertpass")) {
            int argIndex = argList.indexOf("--usercertpass");
            String userCertPassword = argList.get(argIndex + 1);
            System.out.println("loading custom --usercertpass == " + userCertPassword);
            settings.setUserCertPassword(userCertPassword);
        }
        // when turning on failover add --failover true
        if (argList.contains("--failover")) {
            int argIndex = argList.indexOf("--failover");
            isFailover = Boolean.parseBoolean(argList.get(argIndex + 1));
        }
        if(argList.contains("--maxidleconnections")){
            int argIndex = argList.indexOf("--maxidleconnections");
            settings.setPoolMaxIdle(Integer.parseInt(argList.get(argIndex+1)));
        }
        if(argList.contains("--maxconnections")){
            int argIndex = argList.indexOf("--maxconnections");
            settings.setMaxConnections(Integer.parseInt(argList.get(argIndex+1)));
        }
        settings.setTestOnBorrow(true);
        settings.setConnectionTimeoutMillis(120000);
        settings.setNumberOfMinutesForWaitDuration(1);
        settings.setNumTestsPerEvictionRun(10);
        settings.setPoolMinIdle(0);
        settings.setRequestTimeoutMillis(12000);
        settings.setTestOnReturn(false); // if idle, they will be mostly removed anyway
        settings.setTestOnCreate(true);
        if (isFastMode(argList)) {
            // each thread holds at most one connection at a time, so one connection per thread means no waiting
            int poolSize = settings.getMaxConnections();
            if (!argList.contains("--maxconnections")) {
                int numberOfThreads = argList.contains("--numberofthreads") ?
                        Integer.parseInt(argList.get(argList.indexOf("--numberofthreads") + 1)) : 100; // Main's default
                poolSize = Math.max(numberOfThreads, FAST_MODE_MIN_CONNECTIONS);
                settings.setMaxConnections(poolSize);
            }
            settings.setFastMode(true);
            settings.setPoolMaxIdle(poolSize); // never close a returned connection...
            settings.setPoolMinIdle(poolSize); // ...and open them all up front
            settings.setTestOnBorrow(false); // no PING before every query
            settings.setTestOnCreate(false);
            settings.setTestOnReturn(false);
            // idle connections are still checked (testWhileIdle) in the background every 30 seconds
            settings.setTimeBetweenEvictionRunsMilliseconds(30000);
            settings.setNumTestsPerEvictionRun(poolSize);
            settings.setMinEvictableIdleTimeMilliseconds(60 * 60 * 1000); // keep idle connections for an hour
            System.out.println("loading custom --fast_mode == true (pool of " + poolSize +
                    " connections opened up front, no PING per query; sized for ~" + FAST_MODE_TARGET_QUERIES_PER_SECOND + " queries/second)");
            if (isFailover) {
                System.out.println("NOTE: --fast_mode does not change the connection pools used by --failover");
            }
        }

        if (isFailover){
            settings2 = new JedisConnectionHelperSettings();
            if (argList.contains("--host2")) {
                int argIndex = argList.indexOf("--host2");
                settings2.setRedisHost(argList.get(argIndex + 1));
            }
            if (argList.contains("--port2")) {
                int argIndex = argList.indexOf("--port2");
                settings2.setRedisPort(Integer.parseInt(argList.get(argIndex + 1)));
            }
            if (argList.contains("--user2")) {
                int argIndex = argList.indexOf("--user2");
                settings2.setUserName(argList.get(argIndex + 1));
            }
            if (argList.contains("--password2")) {
                int argIndex = argList.indexOf("--password2");
                settings2.setPassword(argList.get(argIndex + 1));
                settings2.setUsePassword(true);
            }
            if(argList.contains("--maxidleconnections")){
                int argIndex = argList.indexOf("--maxidleconnections");
                settings2.setPoolMaxIdle(Integer.parseInt(argList.get(argIndex+1)));
            }
            if(argList.contains("--maxconnections")){
                int argIndex = argList.indexOf("--maxconnections");
                settings2.setMaxConnections(Integer.parseInt(argList.get(argIndex+1)));
            }
            // both endpoints share the same TLS settings
            settings2.setUseSSL(settings.isUseSSL());
            settings2.setInsecure(settings.isInsecure());
            settings2.setCaCertPath(settings.getCaCertPath());
            settings2.setCaCertPassword(settings.getCaCertPassword());
            settings2.setUserCertPath(settings.getUserCertPath());
            settings2.setUserCertPassword(settings.getUserCertPassword());
            settings2.setTestOnBorrow(true);
            settings2.setConnectionTimeoutMillis(120000);
            settings2.setNumberOfMinutesForWaitDuration(1);
            settings2.setNumTestsPerEvictionRun(10);
            settings2.setPoolMinIdle(0);
            settings2.setRequestTimeoutMillis(12000);
            settings2.setTestOnReturn(false); // if idle, they will be mostly removed anyway
            settings2.setTestOnCreate(true);
            JedisConnectionHelper failoverHelper = null;
            try{
                // only use a single connection based on the hostname (not ipaddress) if possible
                failoverHelper = new JedisConnectionHelper(settings,settings2);
            }catch(Throwable t){
                t.printStackTrace();
                try{
                    Thread.sleep(4000);
                }catch(InterruptedException ie){}
                // give it another go - in case the first attempt was just unlucky:
                // only use a single connection based on the hostname (not ipaddress) if possible
                failoverHelper = new JedisConnectionHelper(settings,settings2);
            }
            return failoverHelper.getUnifiedJedis();
        }
        else {
            JedisConnectionHelper connectionHelper = null;
            try{
                // only use a single connection based on the hostname (not ipaddress) if possible
                connectionHelper = new JedisConnectionHelper(settings);
            }catch(Throwable t){
                t.printStackTrace();
                try{
                    Thread.sleep(4000);
                }catch(InterruptedException ie){}
                // give it another go - in case the first attempt was just unlucky:
                // only use a single connection based on the hostname (not ipaddress) if possible
                connectionHelper = new JedisConnectionHelper(settings);
            }
            return (UnifiedJedis) connectionHelper.getPooledJedis();
        }
    }

    /**
     * Used when you want to send a batch of commands to the Redis Server
     * @return Pipeline
     */
    public Pipeline getPipeline(){
        return  new Pipeline(jedisPooled.getPool().getResource());
    }


    /**
     * Assuming use of Jedis 4.3.1:
     * https://github.com/redis/jedis/blob/82f286b4d1441cf15e32cc629c66b5c9caa0f286/src/main/java/redis/clients/jedis/Transaction.java#L22-L23
     * @return Transaction
     */
    public Transaction getTransaction(){
        return new Transaction(getPooledJedis().getPool().getResource());
    }

    /**
     * Obtain the default object used to perform Redis commands
     * @return JedisPooled
     */
    public JedisPooled getPooledJedis(){
        return jedisPooled;
    }

    /**
     * Obtain the default object used to perform Redis commands
     * @return UnifiedJedis
     */
    public UnifiedJedis getUnifiedJedis(){
        return unifiedJedis;
    }

    /**
     * Use this to build the URI expected in this classes' Constructor
     * @param host
     * @param port
     * @param username
     * @param password
     * @return
     */
    public static URI buildURI(String host, int port, String username, String password){
        URI uri = null;
        try {
            if (!("".equalsIgnoreCase(password))) {
                uri = new URI("redis://" + username + ":" + password + "@" + host + ":" + port);
            } else {
                uri = new URI("redis://" + host + ":" + port);
            }
        } catch (URISyntaxException use) {
            use.printStackTrace();
            System.exit(1);
        }
        return uri;
    }

    private static SSLSocketFactory createSslSocketFactory(
            String caCertPath, String caCertPassword, String userCertPath, String userCertPassword)
            throws IOException, GeneralSecurityException {

        KeyStore keyStore = KeyStore.getInstance("pkcs12");
        keyStore.load(new FileInputStream(userCertPath), userCertPassword.toCharArray());

        KeyStore trustStore = KeyStore.getInstance("jks");
        trustStore.load(new FileInputStream(caCertPath), caCertPassword.toCharArray());

        TrustManagerFactory trustManagerFactory = TrustManagerFactory.getInstance("X509");
        trustManagerFactory.init(trustStore);

        KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance("PKIX");
        keyManagerFactory.init(keyStore, userCertPassword.toCharArray());

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(keyManagerFactory.getKeyManagers(), trustManagerFactory.getTrustManagers(), null);

        return sslContext.getSocketFactory();
    }

    // trusts any server certificate; a client cert is only presented if the keystore file exists
    private static SSLSocketFactory createInsecureSslSocketFactory(String userCertPath, String userCertPassword)
            throws IOException, GeneralSecurityException {

        KeyManager[] keyManagers = null;
        if (userCertPath != null && new File(userCertPath).exists()) {
            KeyStore keyStore = KeyStore.getInstance("pkcs12");
            keyStore.load(new FileInputStream(userCertPath), userCertPassword.toCharArray());
            KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance("PKIX");
            keyManagerFactory.init(keyStore, userCertPassword.toCharArray());
            keyManagers = keyManagerFactory.getKeyManagers();
        }

        TrustManager[] trustAll = new TrustManager[]{ new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}
            public void checkServerTrusted(X509Certificate[] chain, String authType) {}
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }};

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(keyManagers, trustAll, null);

        return sslContext.getSocketFactory();
    }

    // auth and TLS settings shared by the single-endpoint and failover connections
    private static DefaultJedisClientConfig.Builder clientConfigBuilder(JedisConnectionHelperSettings bs){
        DefaultJedisClientConfig.Builder builder = DefaultJedisClientConfig.builder().user(bs.getUserName());
        if(bs.isUsePassword()){
            builder.password(bs.getPassword());
        }
        if(bs.isUseSSL()){ // manage client-side certificates to allow SSL handshake for connections
            SSLSocketFactory sslFactory = null;
            try{
                if(bs.isInsecure()){
                    sslFactory = createInsecureSslSocketFactory(bs.getUserCertPath(), bs.getUserCertPassword());
                }else {
                    sslFactory = createSslSocketFactory(
                            bs.getCaCertPath(),
                            bs.getCaCertPassword(), // use the password you specified for keytool command
                            bs.getUserCertPath(),
                            bs.getUserCertPassword() // use the password you specified for openssl command
                    );
                }
            }catch(Throwable sslStuff){
                sslStuff.printStackTrace();
                System.exit(1);
            }
            builder.sslSocketFactory(sslFactory) // key/trust details
                    .ssl(true);
        }
        return builder;
    }

    public JedisConnectionHelper(JedisConnectionHelperSettings bs, JedisConnectionHelperSettings bs2){
        System.out.println("Creating JedisConnectionHelper for failover with "+bs+" \nand\n "+bs2);
        JedisClientConfig config = clientConfigBuilder(bs).build();
        JedisClientConfig config2 = clientConfigBuilder(bs2).build();
        redis.clients.jedis.MultiClusterClientConfig.ClusterConfig[] clientConfigs = new redis.clients.jedis.MultiClusterClientConfig.ClusterConfig[2];
        clientConfigs[0] = new redis.clients.jedis.MultiClusterClientConfig.ClusterConfig(new HostAndPort(bs.getRedisHost(), bs.getRedisPort()), config);
        clientConfigs[1] = new redis.clients.jedis.MultiClusterClientConfig.ClusterConfig(new HostAndPort(bs2.getRedisHost(), bs2.getRedisPort()), config2);

        Builder builder = new Builder(clientConfigs);
        builder.circuitBreakerSlidingWindowSize(1);
        builder.circuitBreakerSlidingWindowMinCalls(1);
        builder.circuitBreakerFailureRateThreshold(50.0f);
        builder.retryMaxAttempts(1);

        MultiClusterPooledConnectionProvider provider = new MultiClusterPooledConnectionProvider(builder.build());
        FailoverReporter reporter = new FailoverReporter();
        provider.setClusterFailoverPostProcessor(reporter);
        provider.setActiveMultiClusterIndex(1);

        this.unifiedJedis = new UnifiedJedis(provider);

        this.connectionProvider = null;
        this.jedisPooled = null;
    }



    public JedisConnectionHelper(JedisConnectionHelperSettings bs){
        System.out.println("Creating JedisConnectionHelper with "+bs);
        HostAndPort address = new HostAndPort(bs.getRedisHost(), bs.getRedisPort());
        if(bs.isUsePassword()){
            System.out.println("\n\nUsing user: "+bs.getUserName()+" / password l!3*^rs@"+bs.getPassword());
        }
        JedisClientConfig clientConfig = clientConfigBuilder(bs)
                .connectionTimeoutMillis(bs.getConnectionTimeoutMillis()).socketTimeoutMillis(bs.getRequestTimeoutMillis()).build(); // timeout and client settings
        GenericObjectPoolConfig<Connection> poolConfig = new ConnectionPoolConfig();
        poolConfig.setMaxIdle(bs.getPoolMaxIdle());
        poolConfig.setMaxTotal(bs.getMaxConnections());
        poolConfig.setMinIdle(bs.getPoolMinIdle());
        poolConfig.setMaxWait(Duration.ofMinutes(bs.getNumberOfMinutesForWaitDuration()));
        poolConfig.setTestOnCreate(bs.isTestOnCreate());
        poolConfig.setTestOnBorrow(bs.isTestOnBorrow());
        poolConfig.setNumTestsPerEvictionRun(bs.getNumTestsPerEvictionRun());
        poolConfig.setBlockWhenExhausted(bs.isBlockWhenExhausted());
        poolConfig.setMinEvictableIdleTime(Duration.ofMillis(bs.getMinEvictableIdleTimeMilliseconds()));
        poolConfig.setTimeBetweenEvictionRuns(Duration.ofMillis(bs.getTimeBetweenEvictionRunsMilliseconds()));

        this.connectionProvider = new PooledConnectionProvider(new ConnectionFactory(address, clientConfig), poolConfig);
        this.jedisPooled = new JedisPooled(connectionProvider);
        if(bs.getPoolMinIdle() > 0){
            try {
                jedisPooled.getPool().preparePool(); // open minIdle connections now instead of during the test
            }catch(Exception e){
                e.printStackTrace();
            }
        }
        this.unifiedJedis = null;
    }
}
