package com.redislabs.sa.ot.mtst;
import com.redislabs.sa.ot.city.CityDataLoader;
import com.redislabs.sa.ot.util.JedisConnectionHelper;
import com.redislabs.sa.ot.util.PropertyFileFetcher;
import redis.clients.jedis.*;
import redis.clients.jedis.exceptions.JedisConnectionException;
import redis.clients.jedis.search.*;
import redis.clients.jedis.search.FieldName;
import redis.clients.jedis.search.aggr.*;
import java.io.BufferedReader;
import java.io.InputStreamReader;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 *
 * Please note - this program does not load data into Redis!!
 * It expects you to point it at an existing data set and Search index
 * (the exceptions are --loadcitydata true and --load_usa_city_big_data true which load
 *  Canadian and/or USA city Hashes and create IDX_cities)
 *
 *  A simple way to load matching JSON-based data can be found here:
 *  https://github.com/owentechnologist/zewtopia_wrkshop_scripts/blob/master/add_json_entities_and_search.md
 *
 * To invoke this class use:
 * mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host 192.168.1.21 --port 12000 --user applicationA --password "secretpass" --idxname idxa_zew_events --querycountperthread 10 --limitsize 50 --numberofthreads 10 --pausebetweenthreads 50"
 * mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host 192.168.1.21 --port 12000 --idxname idxa_zew_events --querycountperthread 10 --limitsize 100 --numberofthreads 10 --pausebetweenthreads 50"
 *
 * NOTE THAT YOU CAN PROVIDE YOUR OWN DATASET AND INDEX ALONG WITH YOUR OWN QUERY PARAMS
 * The program expects you to use a naming convention for the properties files that hold the queries
 * <idx_name><PropertyFilePurpose>.properties
 * Examples:
 * idx_eventjsonQueryStrings.properties
 * idx_eventjsonAliasedReturnFields.properties
 * idx_eventjsonSimpleReturnFields.properties
 * idx_eventjsonAggGroupBy.properties
 * idx_eventjsonAggSortBy.properties
 * idx_eventjsonAggQueryString.properties
 *
 *  * It supports both JSON and Hash search indexes and datasets
 *
 * If you need to specify non-default properties files for dynamic loading of query parameters and result parsing use:
 * mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host 192.168.1.20 --port 10900 --idxname idx_omine --querycountperthread 10 --limitsize 100 --numberofthreads 10 --pausebetweenthreads 50 --querystringspropfilename idx_omineQueryStrings.properties  --simplereturnfieldspropfilename idx_omineSimpleReturnFields.properties --aliasedreturnfieldspropfilename idx_omineAliasedReturnFields.properties"
 *
 * Sample Hash datatype compatible properties files are found in the resources folder with the prefix 'Hash'
 * You can invoke this program by using those alternate properties like this:
 * mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host 192.168.1.21 --port 14787 --idxname idxa_zew --querycountperthread 10 --limitsize 100 --numberofthreads 10 --pausebetweenthreads 50 --querystringspropfilename HashQueryStrings.properties  --simplereturnfieldspropfilename HashSimpleReturnFields.properties --aliasedreturnfieldspropfilename HashAliasedReturnFields.properties"
 *
 *  A simple way to load matching Hash-based data can be found here:
 *  https://github.com/owentechnologist/zewtopia_wrkshop_scripts/blob/master/populate_zew_animals.lua.md
 *
 */
public class Main {

    static String PERFORMANCE_TEST_THREAD_COUNTER = "com.redislabs.sa.ot.mtst:PERFORMANCE_TEST_THREAD_COUNTER"+System.nanoTime();
    static String ALL_RESULTS_SORTED_SET="com.redislabs.sa.ot.mtst:allresults:Z:"+System.nanoTime();
    static String INDEX_ALIAS_NAME = "idxa_zew_events";
    static long systemTestStartTime = System.currentTimeMillis();
    static boolean multiValueSearch = false;
    static int dialectVersion = 2;//Dialect 3 is needed for complete multi-value results
    static int queryCountPerThread = 100;
    static String simpleReturnFieldsPropFileName = "idxa_zew_eventsSimpleReturnFields.properties";
    static String aliasedReturnFieldsPropFileName = "idxa_zew_eventsAliasedReturnFields.properties";
    static long performanceKeysTTL = 60*60*24; // keys used in perf tests last 24 hours unless deleted by new test or user
    static String ftQueryStringsPropFileName = "idxa_zew_eventsQueryStrings.properties";
    static String agQueryStringsPropFileName = "idxa_zew_eventsAggQueryStrings.properties";
    static String aggQueryGroupByPropFileName = "idxa_zew_eventsAggGroupBy.properties";
    static String aggQuerySortByPropFileName = "idxa_zew_eventsAggSortBy.properties";
    static boolean useSleep = true;
    static boolean useAggregateQueries = false;
    static Boolean useReduce = null;//this state causes 50% to use "reduce count"
    static boolean useFTQueries =true;
    static boolean loadCityData = false;
    static boolean loadUsaCityBigData = false;
    static int limitSize = 1000;
    static int numberOfThreads = 100;
    static int pauseBetweenThreads = 100;//milliseconds

    public static void main(String[] args){
        ArrayList<String> argList =null;
        UnifiedJedis jedis = null;

        ArrayList<RedisSearchTestBase> searchTesters = new ArrayList<>();
        ArrayList<String> ftSearchQueries = null;
        ArrayList<String> aggSearchQueries = null;

        if(args.length>0){
            argList = new ArrayList<>(Arrays.asList(args));
            if(argList.contains("--idxname")){
                int argIndex = argList.indexOf("--idxname");
                INDEX_ALIAS_NAME = argList.get(argIndex+1);
                System.out.println("loading custom --idxname == "+INDEX_ALIAS_NAME);

                agQueryStringsPropFileName = INDEX_ALIAS_NAME+"AggQueryStrings.properties";
                aggQueryGroupByPropFileName = INDEX_ALIAS_NAME+"AggGroupBy.properties";
                aggQuerySortByPropFileName = INDEX_ALIAS_NAME+"AggSortBy.properties";
                ftQueryStringsPropFileName = INDEX_ALIAS_NAME+"QueryStrings.properties";
                simpleReturnFieldsPropFileName = INDEX_ALIAS_NAME+"SimpleReturnFields.properties";
                aliasedReturnFieldsPropFileName = INDEX_ALIAS_NAME+"AliasedReturnFields.properties";
            }
            if(argList.contains("--multivalue")){
                int argIndex = argList.indexOf("--multivalue");
                multiValueSearch = Boolean.parseBoolean(argList.get(argIndex+1));
                if(multiValueSearch){
                    dialectVersion=3;
                }
            }
            if(argList.contains("--usesleep")){
                int argIndex = argList.indexOf("--usesleep");
                useSleep = Boolean.parseBoolean(argList.get(argIndex+1));
                System.out.println("loading custom --usesleep == "+useSleep);
            }
            if(argList.contains("--querycountperthread")){
                int argIndex = argList.indexOf("--querycountperthread");
                queryCountPerThread = Integer.parseInt(argList.get(argIndex+1));
                System.out.println("loading custom --querycountperthread == "+queryCountPerThread);
            }
            if(argList.contains("--pausebetweenthreads")){
                int argIndex = argList.indexOf("--pausebetweenthreads");
                pauseBetweenThreads = Integer.parseInt(argList.get(argIndex+1));
                System.out.println("loading custom --pausebetweenthreads == "+pauseBetweenThreads);
            }
            if(argList.contains("--numberofthreads")){
                int argIndex = argList.indexOf("--numberofthreads");
                numberOfThreads = Integer.parseInt(argList.get(argIndex+1));
                System.out.println("loading custom --numberofthreads == "+numberOfThreads);
            }
            if(argList.contains("--limitsize")){
                int argIndex = argList.indexOf("--limitsize");
                limitSize = Integer.parseInt(argList.get(argIndex+1));
                System.out.println("loading custom --limitsize == "+limitSize);
            }
            if(argList.contains("--aggquerystringspropfilename")){
                int argIndex = argList.indexOf("--aggquerystringspropfilename");
                Main.agQueryStringsPropFileName = argList.get(argIndex + 1);
                System.out.println("loading custom --aggquerystringspropfilename == "+agQueryStringsPropFileName);
            }
            if(argList.contains("--simplereturnfieldspropfilename")){
                int argIndex = argList.indexOf("--simplereturnfieldspropfilename");
                simpleReturnFieldsPropFileName = argList.get(argIndex + 1);
                System.out.println("loading custom --simplereturnfieldspropfilename == "+simpleReturnFieldsPropFileName);
            }
            if(argList.contains("--aliasedreturnfieldspropfilename")){
                int argIndex = argList.indexOf("--aliasedreturnfieldspropfilename");
                aliasedReturnFieldsPropFileName = argList.get(argIndex + 1);
                System.out.println("loading custom --aliasedreturnfieldspropfilename == "+aliasedReturnFieldsPropFileName);
            }
            if(argList.contains("--querystringspropfilename")){
                int argIndex = argList.indexOf("--querystringspropfilename");
                ftQueryStringsPropFileName = argList.get(argIndex + 1);
                System.out.println("loading custom --querystringspropfilename == "+ ftQueryStringsPropFileName);
            }
            if (argList.contains("--testaggregation")) {
                int argIndex = argList.indexOf("--testaggregation");
                useAggregateQueries = Boolean.parseBoolean(argList.get(argIndex + 1));
                System.out.println("loading custom --testaggregation == " + useAggregateQueries);
            }
            if (argList.contains("--reduce")) {
                int argIndex = argList.indexOf("--reduce");
                useReduce = Boolean.parseBoolean(argList.get(argIndex + 1));
                System.out.println("loading custom --reduce == " + useReduce);
            }
            if (argList.contains("--testft")) {
                int argIndex = argList.indexOf("--testft");
                useFTQueries = Boolean.parseBoolean(argList.get(argIndex + 1));
                System.out.println("loading custom --testft == " + useFTQueries);
            }
            if (argList.contains("--loadcitydata")) {
                int argIndex = argList.indexOf("--loadcitydata");
                loadCityData = Boolean.parseBoolean(argList.get(argIndex + 1));
                System.out.println("loading custom --loadcitydata == " + loadCityData);
            }
            if (argList.contains("--load_usa_city_big_data")) {
                int argIndex = argList.indexOf("--load_usa_city_big_data");
                loadUsaCityBigData = Boolean.parseBoolean(argList.get(argIndex + 1));
                System.out.println("loading custom --load_usa_city_big_data == " + loadUsaCityBigData);
            }
        }
        long pauseMillis = (pauseBetweenThreads * 2) + (limitSize / 10);
        if(argList != null && JedisConnectionHelper.isFastMode(argList) && useSleep && pauseMillis > 0){
            System.out.println("\nWARNING: --fast_mode is on but threads still pause "+pauseMillis+" ms between queries,"+
                    " capping throughput at roughly "+(numberOfThreads * 1000 / pauseMillis)+" queries/second."+
                    " Add --usesleep false (or more --numberofthreads) for maximum throughput.\n");
        }
        //now that we have the (possibly) new properties files assigned to their variables...
        if(useFTQueries) {
            ftSearchQueries = loadFTSearchQueries();
        }
        if(useAggregateQueries){
            aggSearchQueries = loadAggSearchQueries();
        }


        //Have to do this before the test kicks off!
        UnifiedJedis connection= JedisConnectionHelper.initRedisConnection(args);
        if(loadCityData){
            CityDataLoader.loadCitiesAndCreateIndex(connection, CityDataLoader.CityDataSet.CANADA);
        }
        if(loadUsaCityBigData){
            CityDataLoader.loadCitiesAndCreateIndex(connection, CityDataLoader.CityDataSet.USA);
        }
        jedis = connection;
        jedis.set(PERFORMANCE_TEST_THREAD_COUNTER,"0");
        System.out.println("PERFORMANCE_TEST_THREAD_COUNTER SET TO: "+jedis.get(PERFORMANCE_TEST_THREAD_COUNTER));
        jedis.del(ALL_RESULTS_SORTED_SET);

        for(int x= 0;x<numberOfThreads;x++){
            if(useAggregateQueries) {
                AggregateSearchTest agTest = new AggregateSearchTest();
                agTest.setIndexAliasName(INDEX_ALIAS_NAME);
                agTest.setTestInstanceID("#" + (x + 1));
                agTest.setJedis(jedis);
                agTest.setNumberOfResultsLimit(limitSize);
                agTest.setTimesToQuery(queryCountPerThread);
                agTest.setMillisecondPauseBetweenQueryExecutions((pauseBetweenThreads * 2) + (limitSize / 10)); // this seems reasonable to me as clients getting large results back will take more time to process them before issuing new queries- adjust if you need to
                agTest.setUseSleep(useSleep);
                agTest.setSearchQueries(aggSearchQueries);
                agTest.setUseReducer(useReduce);
                agTest.init(); // specify groupby query params
                searchTesters.add(agTest);
            }
            if(useFTQueries) {
                FTSearchTest test = new FTSearchTest();
                test.setIndexAliasName(INDEX_ALIAS_NAME);
                test.setTestInstanceID("#" + (x + 1));
                test.setJedis(jedis);
                test.setNumberOfResultsLimit(limitSize);
                test.setTimesToQuery(queryCountPerThread);
                test.setMillisecondPauseBetweenQueryExecutions((pauseBetweenThreads * 2) + (limitSize / 10)); // this seems reasonable to me as clients getting large results back will take more time to process them before issuing new queries- adjust if you need to
                test.setUseSleep(useSleep);
                test.setSearchQueries(ftSearchQueries);
                test.init(); // specify query params
                searchTesters.add(test);
            }
        }
        for(RedisSearchTestBase searchTest:searchTesters){
            try {
                Thread.sleep(pauseBetweenThreads);
            }catch(Throwable t){}
            Thread t = new Thread(searchTest);
            t.start();
        }
        System.out.println("\nEach thread will execute queries using some or all of the following filters: (selected at random each time a thread fires a query)");
        if(ftSearchQueries != null){
            System.out.println("FT.SEARCH filters from "+ftQueryStringsPropFileName+":");
            for(String q: ftSearchQueries){
                System.out.println("\t"+q);
            }
        }
        if(aggSearchQueries != null){
            System.out.println("FT.AGGREGATE filters from "+agQueryStringsPropFileName+":");
            for(String q: aggSearchQueries){
                System.out.println("\t"+q);
            }
        }
        //wait to determine test has ended before getting results:
        waitForCompletion(false,jedis,searchTesters.size());

        for(RedisSearchTestBase test:searchTesters){
            PipelineBase jedisPipeline = jedis.pipelined();
            ArrayList<AtomicLong> numericResults = test.getPerfTestNumericResults();
            ArrayList<String> stringResults = test.getPerfTestResults();
            String threadId = "Thread "+stringResults.get(0).split(":")[0];
            long totalMilliseconds =0l;
            long avgDuration = 0l;
            int resultsCounter =0;
            for(AtomicLong time:numericResults){
                totalMilliseconds+=time.get();
                jedisPipeline.zadd(ALL_RESULTS_SORTED_SET,time.get(),"Thread "+stringResults.get(resultsCounter));
                resultsCounter++;
            }
            jedisPipeline.sync();
            jedisPipeline.close(); //very important to close the pipeline!!!!
            avgDuration = totalMilliseconds/numericResults.size();
            System.out.println(threadId+" avg execution time (milliseconds) was: "+avgDuration);
            if(totalMilliseconds>1000) {
                System.out.println(threadId + " total execution time (seconds) was: " + totalMilliseconds / 1000);
            }else{
                System.out.println(threadId + " total execution time (milliseconds) was: " + totalMilliseconds);
            }

        }
        long totalResultsCaptured = jedis.zcard(ALL_RESULTS_SORTED_SET);
        System.out.println("\nAcross "+totalResultsCaptured+" unique results captured, latencies look like this:");

        System.out.println("Lowest Recorded roundtrip: "+jedis.zrange(ALL_RESULTS_SORTED_SET,0,0));
        long millis05Index = (long) (totalResultsCaptured*.05);
        System.out.println("5th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis05Index,millis05Index));
        long millis10Index = (long) (totalResultsCaptured*.1);
        System.out.println("10th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis10Index,millis10Index));
        long millis25Index = (long) (totalResultsCaptured*.25);
        System.out.println("25th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis25Index,millis25Index));
        long millis50Index = (long) (totalResultsCaptured*.5);
        System.out.println("50th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis50Index,millis50Index));
        long millis75Index = (long) (totalResultsCaptured*.75);
        System.out.println("75th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis75Index,millis75Index));
        long millis90Index = (long) (totalResultsCaptured*.9);
        System.out.println("90th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis90Index,millis90Index));
        long millis95Index = (long) (totalResultsCaptured*.95);
        System.out.println("95th percentile: "+jedis.zrange(ALL_RESULTS_SORTED_SET,millis95Index,millis95Index));
        System.out.println("Highest Recorded roundtrip: "+jedis.zrange(ALL_RESULTS_SORTED_SET,(totalResultsCaptured-1),(totalResultsCaptured-1)));
        System.out.println("\n\t"+jedis.get("throughputEstimateStatement"));
        System.out.println("\nFull results are available in this key in your Redis database: "+ALL_RESULTS_SORTED_SET);
        jedis.expire(ALL_RESULTS_SORTED_SET,Main.performanceKeysTTL);
        System.out.println("\nPlease check the --> slowlog <-- on your Redis database to determine if any slowness is serverside or driven by client or network limits\n\n");
    }

    static void waitForCompletion(boolean userDriven, UnifiedJedis jedis, int threadsExpected){
        boolean noResultsYet = true;
        if(userDriven) {
            System.out.println("Pausing... \n\n\tPlease hit enter when all test threads have completed...");
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(System.in));
            try {
                reader.readLine();
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }else{
            System.out.println("Waiting for results to come in from our threads...   ");
            while(noResultsYet){
                try{
                    Thread.sleep(1000);
                    try {
                        jedis.dbSize();
                    }catch(JedisConnectionException exception) {
                        System.out.println("\nwaitForCompletion() Bad thing Happened: client time (millis) is: " + System.currentTimeMillis() + " " + exception.getMessage());
                    }
                }catch(InterruptedException ie){ie.printStackTrace();}
                if(jedis.exists(PERFORMANCE_TEST_THREAD_COUNTER)) {
                    int threadsCompleted = Integer.parseInt(jedis.get(PERFORMANCE_TEST_THREAD_COUNTER));
                    if(threadsCompleted>0) {
                        System.out.println("\nIt's been "
                                +(System.currentTimeMillis()-systemTestStartTime)
                                +" milliseconds since this program launched and RESULTS SO FAR -->>  \n"
                                + threadsCompleted + " threads have completed their processing...");
                    }else{
                        System.out.print(".");
                    }
                    if (threadsExpected <= threadsCompleted) {
                        noResultsYet = false;
                        jedis.set("throughputEstimateStatement","Throughput per second for the executed Search Queries is approximately: "+(threadsExpected*queryCountPerThread)/((System.currentTimeMillis()-systemTestStartTime)/1000));
                        System.out.println("Throughput per second for the executed Search Queries is approximately: "+(threadsExpected*queryCountPerThread)/((System.currentTimeMillis()-systemTestStartTime)/1000));
                        System.out.println("\nThe program will now Tally up the times taken by each query for each Thread and provide a summary.\n\n");
                    }
                }
            }
        }
        System.out.println("waitForCompletion() exiting");
    }

    /**
     * This method loads the search query parameters as defined in the default file idxa_zew_eventsQueryStrings.properties or
     * if specified in the file pointed to by teh argument:  --querystringspropfilename
     * @return
     */
    static ArrayList<String> loadFTSearchQueries(){
        ArrayList<String> queries =null;
        Properties p = PropertyFileFetcher.loadProps(Main.ftQueryStringsPropFileName);
        if(null==p){
            throw new RuntimeException("Missing properties file: "+Main.ftQueryStringsPropFileName);
        }else {
            queries = new ArrayList<>();
            for (String s : p.stringPropertyNames()) {
                queries.add(p.getProperty(s));
            }
        }
        return queries;
    }
    /**
     * This method loads the search query parameters as defined in the aggregate query file idxa_zew_eventsAggQueryStrings.properties or
     * the derived file when an index_name is specified as a command line arg or...
     * if specified in the file pointed to by the argument:  --aggquerystringspropfilename
     * @return ArrayList of AggregateQueries to use in test
     */
    private static ArrayList<String> loadAggSearchQueries() {
        Properties p = PropertyFileFetcher.loadProps(Main.agQueryStringsPropFileName);
        ArrayList<String> queries = new ArrayList<>();
        for(String s : p.stringPropertyNames()) {
            queries.add(p.getProperty(s));
        }
        return queries;
    }
}

abstract class RedisSearchTestBase implements Runnable{

    ArrayList<String> searchQueries = null;//want to ensure each instance gets agg or reg searches

    static ArrayList<FieldName> fieldsReturned = new ArrayList<>();
    static boolean needToLoadFields=true;
    static boolean showSample = true;
    static boolean showSearchIndexInfo = true;

    ArrayList<String> perfTestResults = new ArrayList<>();
    ArrayList<AtomicLong> perfTestNumericResults = new ArrayList<>();
    String indexAliasName = "";
    String testInstanceID = "";
    UnifiedJedis jedis = null;
    int timesToQuery =1;
    int numberOfResultsLimit = 100;
    long millisecondPauseBetweenQueryExecutions = 500;
    boolean useSleep = true;

    public void setMillisecondPauseBetweenQueryExecutions(long millisecondPauseBetweenQueryExecutions){
        this.millisecondPauseBetweenQueryExecutions = millisecondPauseBetweenQueryExecutions;
    }

    public void setJedis(UnifiedJedis jedis) {
        this.jedis = jedis;
    }

    public void setTestInstanceID(String testInstanceID) {
        this.testInstanceID = testInstanceID;
    }

    public void setSearchQueries(ArrayList<String> searchQueries) {
        this.searchQueries = searchQueries;
    }

    public void setIndexAliasName(String indexAliasName) {
        this.indexAliasName = indexAliasName;
    }

    public void setNumberOfResultsLimit(int numberOfResultsLimit) {
        this.numberOfResultsLimit = numberOfResultsLimit;
    }

    public void setTimesToQuery(int timesToQuery) {
        this.timesToQuery = timesToQuery;
    }

    public void setUseSleep(boolean useSleep) {
        this.useSleep = useSleep;
    }

    @Override
    public void run() {
        for(int x=0;x<timesToQuery;x++){
            try {
                if(useSleep) {
                    Thread.sleep(millisecondPauseBetweenQueryExecutions);
                }
                executeDynamicallyLoadedQuery();
            }catch(InterruptedException ie){ie.getMessage();}
            catch(RuntimeException re){ // e.g. a connection failure during failover - keep going so this thread still reports completion
                System.out.println("\n"+this.getClass()+"\trun() query failed: client time (millis) is: "+System.currentTimeMillis()+" "+re);
            }
        }
        jedis.incr(Main.PERFORMANCE_TEST_THREAD_COUNTER);
        jedis.expire(Main.PERFORMANCE_TEST_THREAD_COUNTER,Main.performanceKeysTTL);//100 minutes max duration
        //System.out.println("\n"+this.getClass()+" ThreadID: "+testInstanceID+" COMPLETED TEST RUN OF: "+timesToQuery+" QUERIES.");
        //System.out.println("PERFORMANCE_TEST_THREAD_COUNTER now equals: "+pool.get(Main.PERFORMANCE_TEST_THREAD_COUNTER));
    }

    public abstract void init();
    public abstract void executeDynamicallyLoadedQuery();

    public ArrayList<String> getPerfTestResults(){
        return perfTestResults;
    }
    public ArrayList<AtomicLong> getPerfTestNumericResults(){
        return perfTestNumericResults;
    }

}

//FIXME: this new class is designed to satisfy Aggregate Queries (class needs completion)
class AggregateSearchTest extends RedisSearchTestBase {
    static ArrayList<String> groupByList = new ArrayList<>();
    static ArrayList<String> sortByList = new ArrayList<>();
    static boolean needToLoadGroupByFields=true;

    Boolean useReducer=false;

    public void setUseReducer(Boolean reducerOn) {
        this.useReducer = reducerOn;
    }

    //
    // This is where the dynamic loading of result attributes to be extracted from the search queries happens
    // in the base query from <IDX_NAME>AggQueryStrings.properties
    // group by fields are defined in :
    //<idx-name>AggGroupBy.properties
    //and sortby fields are defined in :
    //<idx-name>AggSortBy.properties
    //
    public void init(){
        if(showSearchIndexInfo){
            System.out.println("SEARCH_INDEX_INFO: \n\n"+jedis.ftInfo(indexAliasName)+"\n\n");
            showSearchIndexInfo=false; // only show it once across all threads
        }
        if(needToLoadGroupByFields){
            //This will be where agg queries/args/etc are loaded:
            Properties groupByFields = PropertyFileFetcher.loadProps(Main.aggQueryGroupByPropFileName);
            for(String f : groupByFields.stringPropertyNames()){
                groupByList.add(groupByFields.getProperty(f));
            }
            Properties sortByFields = PropertyFileFetcher.loadProps(Main.aggQuerySortByPropFileName);
            for(String f : sortByFields.stringPropertyNames()){
                sortByList.add(sortByFields.getProperty(f));
            }
            needToLoadGroupByFields=false;
        }
    }

    //
     //loading dynamic query params is a major feature of this program
    //
    public void executeDynamicallyLoadedQuery(){
         // aggregation query
         //components of an aggregate Query are:
         /*
         ArrayList<String> groupByFields = new ArrayList<>();
         groupByFields.add("@cost");
         groupByFields.add("@location");
         groupByFields.add("@event_name");
         ArrayList<Reducer> reducerCollection = new ArrayList<>();
         reducerCollection.add(Reducers.count().as("event_match_count"));
         String queryGuts = "@event_name:Petting @cost:[1.00 +inf] " +
                 "@location:Gorilla @location:East -@days:{Tue Wed Thu}";
         AggregationBuilder builder = new AggregationBuilder(queryGuts)
                 .groupBy(groupByFields,reducerCollection).filter("@cost <= 9").dialect(Main.dialectVersion);
         */
        int queryIndex = (int) (System.nanoTime()%searchQueries.size());
        String query = searchQueries.get(queryIndex);
        String[] groupByArgs=null;
        //.sortBy(10, SortedField.asc("@state"))
        String[] sortByArgsBase=null;
        try {
            groupByArgs = groupByList.get(queryIndex).split(",");
        }catch(IndexOutOfBoundsException iobe){
            System.out.println("Issue parsing: "+groupByList.get(queryIndex));
            groupByArgs = new String[]{groupByList.get(queryIndex)};
        }
        try {
            // this version expects a single sort by arg for any one query
            // the direction of the sort will be either asc or desc
            // this direction is specified before the field name and separated from it
            // by a ,  example:  asc,@event_name
            // System.out.println("Testing parse of sortByList: "+sortByList.get(queryIndex));
            sortByArgsBase = sortByList.get(queryIndex).split(",");
        }catch(IndexOutOfBoundsException iobe) {
            System.out.println("Issue parsing: " + sortByList.get(queryIndex));
            sortByArgsBase = new String[]{groupByList.get(queryIndex)};
        }
        ArrayList<String> thisGroupByList = new ArrayList<String>(Arrays.asList(groupByArgs));
        ArrayList<Reducer> reducerCollection = new ArrayList<>();
        if(useReducer==null) {
            if((System.nanoTime()%2)==0) {
                reducerCollection.add(Reducers.count().as("result_count"));
            }
        }else if (useReducer){
            reducerCollection.add(Reducers.count().as("result_count"));
        }//any other value for useReducer must be <false> and results in no reducer
        AggregationBuilder builder=null;
        if(sortByArgsBase[0].equalsIgnoreCase("asc")) {
            builder = new AggregationBuilder(query)
                    .groupBy(thisGroupByList, reducerCollection).sortByAsc(sortByArgsBase[1]).limit(0, numberOfResultsLimit);
        }else if (sortByArgsBase[0].equalsIgnoreCase("desc")){
            builder = new AggregationBuilder(query)
                    .groupBy(thisGroupByList, reducerCollection).sortByDesc(sortByArgsBase[1]).limit(0, numberOfResultsLimit);
        }else{
            builder = new AggregationBuilder(query)
                    .groupBy(thisGroupByList, reducerCollection).limit(0, numberOfResultsLimit);
        }
        long startTime = System.currentTimeMillis();

        AggregationResult ar = jedis.ftAggregate(Main.INDEX_ALIAS_NAME,builder);
        long duration = (System.currentTimeMillis()-startTime);
        perfTestResults.add(testInstanceID+": executed aggregate query: "+query+" (with "+ar.getTotalResults()+" results and limit size of "+numberOfResultsLimit+") Execution took: "+duration+" milliseconds");
        perfTestNumericResults.add(new AtomicLong(duration));
    }
    //default constructor initializes the object
    public AggregateSearchTest(){
        super();
    }

}

class FTSearchTest extends RedisSearchTestBase{

    /**
     * This is where the dynamic loading of result attributes to be extracted from the search queries happens
     * It utilizes the default files idxa_zew_eventsSimpleReturnFields.properties and idxa_zew_eventsAliasedReturnFields.properties
     * unless alternative files are specified using the:
     * --simplereturnfieldspropfilename
     * and
     * --aliasedreturnfieldspropfilename
     * command line arguments
     */
    public void init(){
        if(showSearchIndexInfo){
            System.out.println("SEARCH_INDEX_INFO: \n\n"+jedis.ftInfo(indexAliasName)+"\n\n");
            showSearchIndexInfo=false; // only show it once across all threads
        }
        if(needToLoadFields){
            Properties simpleFields = PropertyFileFetcher.loadProps(Main.simpleReturnFieldsPropFileName);
            for(String f : simpleFields.stringPropertyNames()){
                fieldsReturned.add(FieldName.of(simpleFields.getProperty(f)));
            }
            Properties aliasedFields = PropertyFileFetcher.loadProps(Main.aliasedReturnFieldsPropFileName);

            for(String f : aliasedFields.stringPropertyNames()){
                fieldsReturned.add(FieldName.of(aliasedFields.getProperty(f).split(":")[0]).as(aliasedFields.getProperty(f).split(":")[1]));
            }
            needToLoadFields=false;
        }
    }
    /**
     * This is the method normally used when running this program
     * It leverages the dynamic loading of search parameters which are defined in two possible properties files
     */
    public void executeDynamicallyLoadedQuery(){
        long startTime = System.currentTimeMillis();
        int queryIndex = (int) (System.nanoTime()%searchQueries.size());
        String query = searchQueries.get(queryIndex);
        FieldName[] returnFieldsArg = new FieldName[fieldsReturned.size()];
        int counter = 0;
        for (Iterator<FieldName> it = fieldsReturned.iterator(); it.hasNext(); ) {
            returnFieldsArg[counter] =  it.next();
            counter++;
        }
        SearchResult result = null;
        try {
            result = jedis.ftSearch(indexAliasName, new Query(query)
                    .returnFields(returnFieldsArg)
                    .limit(0, numberOfResultsLimit)
                    .dialect(Main.dialectVersion));
        }catch(Exception exception) {
            long timeOfException=System.currentTimeMillis();
            String message = "";
            System.out.println("\n"+this.getClass()+"\texecuteQueryLoadedReturnFields() Bad thing Happened: client time (millis) is: "+timeOfException+" "+exception.getMessage()+"\trelated Query:   "+query);
            return; // no result to record for a failed query
        }
        if(showSample) {
            //testing query results:
            System.out.println("queryArgs == "+query);
            System.out.println("returnFieldsArgs[0] == "+returnFieldsArg[0]);
            String output="\nNo Results returned";
            if(result.getTotalResults()>0) {
                output = "sample matching document returned: \n" + result.getDocuments().get(0).getId();

                for (Map.Entry<String, Object> e : result.getDocuments().get(0).getProperties()) {
                    output += "\n" + e.getKey() + " " + e.getValue();
                }
            }
            System.out.println("\n"+result.getTotalResults() + " results matched -- " + output);
            showSample=false;
        }

        long duration = (System.currentTimeMillis()-startTime);
        perfTestResults.add(testInstanceID+": executed query: "+query+" (with "+result.getTotalResults()+" results and limit size of "+numberOfResultsLimit+") Execution took: "+duration+" milliseconds");
        perfTestNumericResults.add(new AtomicLong(duration));
    }

    //default constructor initializes the object
    public FTSearchTest(){
        super();
    }
}

//2024-04-15 Programmer notes to self...
// Another way to organize the Aggregate Query might be:
//1. search fields and arguments ex: @city:(Sain*) -@state_or_province:(QC)
//String searchFieldsAndArgs = "@city:(Sain*) -@state_or_province:(QC)";
//2. calculated (applied) fields and arguments ex:
//        AggregationBuilder ab = new AggregationBuilder("hello")
//        .apply("@price/1000", "k")
//        .groupBy("@state", Reducers.avg("@k").as("avgprice"))
//        .filter("@avgprice>=2")
//        .sortBy(10, SortedField.asc("@state"));

//int queryIndex = (int) (System.currentTimeMillis()%aggregateQueries.size());
//String query = aggregateQueries.get(queryIndex);
//AggregationResult ar = pool.ftAggregate("item-index", ab);
//List<Map<String, Object>> s = ar.getResults();
         /*returnFields(
         FieldName.of("location"), // only a single value exists in a document
         FieldName.of("$.times.*.civilian").as("first_event_time"), // only returning 1st time in array due to use of *
         FieldName.of("$.days").as("days"), // multiple days may be returned
         FieldName.of("$.responsible-parties.hosts.[*].email").as("contact_email"), // Returning the first email only even though there could be more
         FieldName.of("$.responsible-parties.hosts.[*].phone").as("contact_phone"), // Returning the first phone only even though there could be more
         FieldName.of("event_name"), // only a single value exists in a document
         FieldName.of("$.times[*].military").as("military1"), // only returning 1st time in array due to use of *
         FieldName.of("$.description")
         ).limit(0,numberOfResultsLimit).dialect(Main.dialectVersion)
         );
         */