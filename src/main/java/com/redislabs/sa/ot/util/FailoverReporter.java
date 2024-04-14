package com.redislabs.sa.ot.util;
import java.util.function.Consumer;


public class FailoverReporter implements Consumer<String> {
    String currentClusterName = "not set";

    public String getCurrentClusterName(){
        return currentClusterName;
    }

    @Override
    public void accept(String clusterName) {
        this.currentClusterName=clusterName;
        System.out.println("<< FailoverReporter >>\nJedis failover to cluster: " + clusterName+"\n<< FailoverReporter >>");
    }
}
