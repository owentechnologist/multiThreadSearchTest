# NEWSFLASH! 
### 2024-04-16 Redis offers a better performance testing solution.
### it is included with Redis Enterprise and also available as source in github
Whenever possible,  use the Redis Enterprise Performance testing tool (that can now execute any command including search) instead of this java program!

A sample command for memtier benchmark follows:

``` memtier_benchmark --command "FT.SEARCH idx_dcp @comments:(Oracle) return 1 $.tableid LIMIT 0 10" --command-ratio 1 --command '"JSON.SET" "key" "$" "{"columnid":10009}"' --command-ratio 10 -n 1000 -t 8 -c 50 --hide-histogram --json-out-file ft.search.json```

a link to the github project for that load testing tool is here: https://github.com/RedisLabs/memtier_benchmark/?tab=readme-ov-file#prerequisites


# And now -- we continue to introduce this java program for multithreaded search load testing... (heck, you might still find it useful)
 
### A script to load JSON data and create a useful search index can be found here:
https://github.com/owentechnologist/LUA_scripting_samples2023/blob/master/json_dcload.md
### matching properties files for the above dcload data are in the resources folder of this java project

#### To test FT.Aggregate  -->You must specify the command line argument: 
```--testaggregation true```

#### As demonstrated, You must also provide the aggregation-specific properties files:
#### : ```<idx-name>AggQueryStrings.properties```
,
#### : ```<idx-name>AggGroupBy.properties```
and
#### : ```<idx-name>AggSortBy.properties```
### by default the REDUCE COUNT behavior for Aggregate Queries alternates on and off
### this affects the size of the marshalled and returned data from the Aggregate Queries  
supply the command line argument:
```--reduce true```
to always reduce every query or use:
```--reduce false```
to never reduce any query

While Redis Search has multiple reducer functions available - There is currently (2024-04-15) no support for other reducers in this project.

#### The ```<index-name>AggSortBy.properties```  file must be present and acorresponding ```<key-num>=```  for each aggregate query found in the other aggregate properties files must exist
#### The sort value can be blank and if so, no sorting for that query will take place

### Samples of the above are in the resources folder

### (Performance/Response is measured from a single JVM as it executes several Threads that each perform search queries)
## As mentioned - you need to provide data and a search index...
(In fact, by building your own dataset and defining and supplying an appropriate index as an argument, you can use this code to test against any index and set of data stored in RediSearch)

In addition to the link above and the idx_dcp related properties files provided, there is a set of LUA scripts provided within the GENERATE_DATA_FOR_idx_eventjsonLuaNotes.txt file included under the resources folder that will generate several thousand keys and a search index for use with the sample idx_eventjson*.properties files

Other sample files are designed to be used with data from an example zoo.

The index for that is idxa_zew_events (actually an alias)

The java code that showcases how to write the zew_event JSON objects into Redis, create an index and query those objects can be found here:
https://github.com/owentechnologist/jsonZewSearch

### <em>The query filters used in this sample code are Strings found in a file called: ```idxa_zew_eventsQueryStrings.properties``` 
### Feel free to edit those once you are familiar with the data set 
### By default, The fields that are marshalled and returned from FT.SEARCH queries are specified in the properties files called: 
### ```<idx-name>SimpleReturnFields.properties``` and ```<idx-name>AliasedReturnFields.properties```
You may edit these files or provide your own files and pass the name of the corresponding index as an arg ```--idxname idxa_zew_events```

(please see the Main.java for all the available args)
</em>

### If using FT.AGGREGATE The queries are built from details that are specified in the properties files called:
```<idx-name>AggQueryStrings.propertie``` 

and 

```<idx-name>AggGroupBy.propertie```

You may edit these files or provide your own files and pass the names of those files as args (please see the Main.java for the available args)
</em>


## This example allows you to test the impact of several things on performance: 
## The primary ones are: 
### 1. number of threads ```--numberofthreads X``` 
### 2. size of response (number of documents/results returned from ft.search) from each query ```--limitsize X```
### 3. Size of initial pool for usable connections to Redis (defaults to 1 - should equal or exceed total concurrent thread activity) ```--maxconnections X```
### 4. Choosing to set ```--usesleep false``` when false , threads do not pause between queries.  Latency might go up on the tail but throughput also goes up
### 5. ```--fast_mode``` - tunes the connection pool for throughput (sized for ~2000 queries/second):
* one connection per thread (at least 20 = 2000 queries/second x 10ms per query), or exactly ```--maxconnections``` if given, all opened up front and never closed during the test
* no PING before each query (```testOnBorrow``` is off) - idle connections are checked in the background every 30 seconds instead
* the per-query sleep usually limits throughput more than the pool does, so combine it with ```--usesleep false``` (the program warns when the sleep caps throughput)
* not applied to ```--failover``` connections (Jedis 5.1 does not expose their pool settings)

#### Getting the most throughput out of ```--fast_mode```
1. Turn off the sleep: ```--usesleep false```. With it on, each thread waits ```(pausebetweenthreads * 2) + (limitsize / 10)``` milliseconds between queries (300 ms with the defaults), which caps a thread at a few queries per second no matter how the pool is tuned.
2. Keep ```--pausebetweenthreads``` small (for example 10): with the sleep off it only staggers thread start-up, and a long stagger means early threads finish before the last ones start.
3. Size ```--numberofthreads``` for the rate you want: threads needed = target queries/second x query round trip in seconds. For 2000 queries/second at 10 ms per query that is 20 threads; at 2 ms it is only 4. More threads than that mostly adds queueing (higher latency) rather than throughput - start at the calculated number and raise it until queries/second stops climbing.
4. Size ```--querycountperthread``` so the test runs for at least 30-60 seconds: queries per thread = target queries/second x seconds / threads. For 2000 queries/second for 60 seconds on 20 threads that is 6000. Short runs are dominated by start-up, and the throughput estimate counts whole seconds, so a 1-2 second run reports a very rough number.
5. Keep ```--limitsize``` small unless large result sets are what you want to measure: returning more documents per query costs network and client time.

```
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host myredis.example.com --port 12000 --idxname IDX_cities --fast_mode --usesleep false --numberofthreads 20 --querycountperthread 6000 --pausebetweenthreads 10 --limitsize 10"
```
)

Arguments you can provide include:
* --host (the host address/endpoint of your redis instance hosting search) 
1.   example: 192.168.1.21
* --port (the port address/endpoint of your redis instance hosting search)
1. example:  12000 
* --idxname (the name of the search index or alias you want used during th testing)
1. example:  idxa_zew_events  (this will be used to derive properties file names unless they are explicitly provided)
* --querycountperthread (The number of query executions for each thread to perform ) 
1. example:  100 
* --limitsize (The number of rows of results to marshal and return to the calling client from Redis [think pagination] ) 
1. example:  100 
* --numberofthreads (The number of threads to spin up during this test)
1. example:  50
* --pausebetweenthreads (the number of milliseconds to pause before starting each new Thread)
1. example: 250
### (note that --pausebetweenthreads only affects the initialization time - not time between queries for that thread)
* --querystringspropfilename 
1. example:  HashQueryStrings.properties 
* --simplereturnfieldspropfilename 
1. example: HashSimpleReturnFields.properties 
* --aliasedreturnfieldspropfilename 
1. example: HashAliasedReturnFields.properties
### To invoke this class use maven like this:

```
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host whatahost.southcentralus.redisenterprise.cache.azure.net --password Vakhcpassword= --port 10000 --idxname idxa_zew_events --querycountperthread 10 --limitsize 1000 --numberofthreads 10 --pausebetweenthreads 50 --testaggregation true --testft true --maxidleconnections 10 --maxconnections 10"
```

Or if you have no user password to worry about:
```
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host 192.168.1.21 --port 12000 --idxname idxa_zew_events --pausebetweenthreads 50 --querycountperthread 10 --limitsize 100 --numberofthreads 100"
```

A more complete example run command might look like this:

``` mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host ahost.myus.redisenterprise.cache.azure.net --password VakpasswordfQ= --port 10000 --idxname idx_dcp --querycountperthread 100 --limitsize 1000 --numberofthreads 20 --pausebetweenthreads 50 --testaggregation true --testft true --maxidleconnections 10 --maxconnections 40 --reduce true --multivalue true --usesleep false" ```

## The program will run with your settings until all threads are complete and then show the avg latency per thread for the specified number of queries executed as well as the total clock time experienced by the client threads waiting for results.
The default of:  ```--usesleep true```  causes a variable pause between query executions by each thread.  This is currently calculated as: ((pauseBetweenThreads*2)+(limitSize/10))  So, a 1000 limitsize with 50 millisecond pause between threads makes for 200 millis pause between each query execution by a thread.
The justification for this is real-world applications process the data they receive. The larger the result set, the longer a client is likely to spend processing it before fetching more

## Here is a sample run against the search index created in the JSON example found here:  https://github.com/owentechnologist/jsonZewSearch   
``` 
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host 192.168.1.20 --port 12000 --idxname idxa_zew_events --querycountperthread 100 --limitsize 50 --numberofthreads 3 --pausebetweenthreads 50  --querystringspropfilename QueryStrings.properties  --simplereturnfieldspropfilename SimpleReturnFields.properties --aliasedreturnfieldspropfilename AliasedReturnFields.properties --maxidleconnections 3" 
[INFO] Scanning for projects...
[INFO] 
[INFO] -----------------< org.example:multiThreadSearchTest >------------------
[INFO] Building multiThreadSearchTest 1.0-SNAPSHOT
[INFO] --------------------------------[ jar ]---------------------------------
[INFO] 
[INFO] --- maven-resources-plugin:2.6:resources (default-resources) @ multiThreadSearchTest ---
[WARNING] Using platform encoding (UTF-8 actually) to copy filtered resources, i.e. build is platform dependent!
[INFO] Copying 13 resources
[INFO] 
[INFO] --- maven-compiler-plugin:3.1:compile (default-compile) @ multiThreadSearchTest ---
[INFO] Nothing to compile - all classes are up to date
[INFO] 
[INFO] --- exec-maven-plugin:3.0.0:java (default-cli) @ multiThreadSearchTest ---
loading custom --idxname == idxa_zew_events
loading custom --port == 12000
loading custom --querycountperthread == 100
loading custom --pausebetweenthreads == 50
loading custom --numberofthreads == 3
loading custom --limitsize == 50
loading custom --simplereturnfieldspropfilename == SimpleReturnFields.properties
loading custom --aliasedreturnfieldspropfilename == AliasedReturnFields.properties
loading custom --querystringspropfilename == QueryStrings.properties
LOADING PROPERTIES FILE: QueryStrings.properties USING CLASSLOADER...
inputStream is now: java.io.BufferedInputStream@7ef72c23
! --> CLASSLOADER LOADED PROPERTIES FILE...
Connection Creation Debug --> 2
SLF4J: Failed to load class "org.slf4j.impl.StaticLoggerBinder".
SLF4J: Defaulting to no-operation (NOP) logger implementation
SLF4J: See http://www.slf4j.org/codes.html#StaticLoggerBinder for further details.
PERFORMANCE_TEST_THREAD_COUNTER SET TO: 0
Connecting to redis://192.168.1.21:12000
SEARCH_INDEX_INFO: 

{max_doc_id=25003, sortable_values_size_mb=1.1444549560546875, inverted_sz_mb=3.9667224884033203, indexing=0, num_records=721201, num_terms=14183, hash_indexing_failures=0, number_of_uses=1601, records_per_doc_avg=14.423443794250488, cursor_stats=[global_idle, 0, global_total, 0, index_capacity, 256, index_total, 0], percent_indexed=1, bytes_per_record_avg=5.7673370838165283, vector_index_sz_mb=0, num_docs=50002, offset_bits_per_record_avg=8.5915002822875977, offset_vectors_sz_mb=0.65598678588867188, doc_table_size_mb=4.0903663635253906, gc_stats=[bytes_collected, 0], offsets_per_term_avg=0.88809505105018616, key_table_size_mb=1.6594486236572266, total_inverted_index_blocks=19027, attributes=[[identifier, $.name, attribute, event_name, type, TEXT, WEIGHT, 1], [identifier, $.cost, attribute, cost, type, NUMERIC, SORTABLE, UNF], [identifier, $.days.*, attribute, days, type, TAG, SEPARATOR, ], [identifier, $.times[*].military, attribute, times, type, TAG, SEPARATOR, ], [identifier, $.location, attribute, location, type, TEXT, WEIGHT, 1], [identifier, $.responsible_parties.hosts[*].name, attribute, contact_name, type, TEXT, WEIGHT, 0.75]], index_name=idx_zew_events, index_definition=[key_type, JSON, prefixes, [zew:activities:], default_score, 1], index_options=[]}


LOADING PROPERTIES FILE: SimpleReturnFields.properties USING CLASSLOADER...
inputStream is now: java.io.BufferedInputStream@27916cc1
! --> CLASSLOADER LOADED PROPERTIES FILE...
LOADING PROPERTIES FILE: AliasedReturnFields.properties USING CLASSLOADER...
inputStream is now: java.io.BufferedInputStream@7a99b4a
! --> CLASSLOADER LOADED PROPERTIES FILE...
Connecting to redis://192.168.1.20:12000
Connecting to redis://192.168.1.21:12000

Each thread will execute queries using some or all of the following filters: (selected at random each time a thread fires a query)
@days:{Sat} @days:{Sun} @times:{09*} -@location:('House')
@contact_name:(Jo* Hu*)
@cost:[-inf 5.00]
@cost:[0.00 0.00]
@contact_name:(Vi* MD*)
@location:('Gorilla House South')
@event_name:(Lla* Do*)
Meerkat MD House East
@cost:[25 25] Petting MD
Waiting for results to come in from our threads...   
queryArgs == @cost:[0.00 0.00]
returnFieldsArgs[0] == location

16699 results matched -- sample matching document returned: 
zew:activities:49727
contact_phone 113.880.4788
event_time_civilian 2:00 PM
event_name Alligator Training
days ["Mon","Tue","Wed","Fri","Sat"]
location Alligator Area East
contact_email Santo@zew.org
event_time_military 1400
queryArgs == Meerkat MD House East
returnFieldsArgs[0] == location

4 results matched -- sample matching document returned: 
zew:activities:24487
contact_phone 144.145.4358
event_time_civilian 10:00 PM
event_name Meerkat Lecture
days ["Mon","Tue","Wed","Thu","Fri","Sat"]
location Meerkat House East
contact_email Tyler@zew.org
event_time_military 2200
queryArgs == @cost:[0.00 0.00]
returnFieldsArgs[0] == location

16699 results matched -- sample matching document returned: 
zew:activities:49727
contact_phone 113.880.4788
event_time_civilian 2:00 PM
event_name Alligator Training
days ["Mon","Tue","Wed","Fri","Sat"]
location Alligator Area East
contact_email Santo@zew.org
event_time_military 1400
.....
It's been 12508 milliseconds since this program launched and RESULTS SO FAR -->>  
3 threads have completed their processing...
Throughput per second for the executed Search Queries is approximately: 25

The program will now Tally up the times taken by each query for each Thread and provide a summary.


Thread #1 avg execution time (milliseconds) was: 6
Thread #1 total execution time (milliseconds) was: 651
Thread #2 avg execution time (milliseconds) was: 6
Thread #2 total execution time (milliseconds) was: 633
Thread #3 avg execution time (milliseconds) was: 5
Thread #3 total execution time (milliseconds) was: 593

Across 123 unique results captured, latencies look like this:
Lowest Recorded roundtrip: [Thread #1: executed query: Meerkat MD House East (with 4 results and limit size of 50) Execution took: 2 milliseconds]
5th percentile: [Thread #2: executed query: @contact_name:(Vi* MD*) (with 17 results and limit size of 50) Execution took: 3 milliseconds]
10th percentile: [Thread #1: executed query: @contact_name:(Jo* Hu*) (with 44 results and limit size of 50) Execution took: 4 milliseconds]
25th percentile: [Thread #2: executed query: @event_name:(Lla* Do*) (with 455 results and limit size of 50) Execution took: 5 milliseconds]
50th percentile: [Thread #1: executed query: @days:{Sat} @days:{Sun} @times:{09*} -@location:('House') (with 1105 results and limit size of 50) Execution took: 7 milliseconds]
75th percentile: [Thread #1: executed query: @cost:[-inf 5.00] (with 33622 results and limit size of 50) Execution took: 9 milliseconds]
90th percentile: [Thread #3: executed query: @location:('Gorilla House South') (with 129 results and limit size of 50) Execution took: 10 milliseconds]
95th percentile: [Thread #3: executed query: @cost:[0.00 0.00] (with 16699 results and limit size of 50) Execution took: 12 milliseconds]
Highest Recorded roundtrip: [Thread #1: executed query: @cost:[0.00 0.00] (with 16699 results and limit size of 50) Execution took: 18 milliseconds]

        Throughput per second for the executed Search Queries is approximately: 25

Full results are available in this key in your Redis database: com.redislabs.sa.ot.mtst:allresults:Z:97817395378731

Please check the --> slowlog <-- on your Redis database to determine if any slowness is serverside or driven by client or network limits


[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
[INFO] Total time:  13.330 s
[INFO] Finished at: 2023-05-30T05:15:05-05:00
[INFO] ------------------------------------------------------------------------

```

### Here is a sample run against the CitySearch IDX created as part of the example found here: https://github.com/owentechnologist/WebRateLimiter  
This project can also load the city data and create ```IDX_cities``` itself - add ```--loadcitydata true``` to the command below.
* it writes one Hash per city (```city_<id>```, 1739 cities - Canadian plus a nod to NY - from the free https://simplemaps.com/ data set in ```src/main/resources/canadacitiesNoQuotes.csv```) and creates ```IDX_cities``` with the same schema as WebRateLimiter (```city``` uses double metaphone phonetic matching)
* if the cities were already loaded the load is skipped, and an existing index is left as-is, so it is safe to leave the flag on
* add ```--load_usa_city_big_data true``` (with or without ```--loadcitydata true```) to add ~30,000 USA cities to the same ```IDX_cities``` index (keys ```city_US<zip>```), for a much bigger data set to search
  * ```src/main/resources/usacitiesNoQuotes.csv``` has one row per city + state built from the zip code data at https://github.com/millbj92/US-Zip-Codes-JSON (MIT License, Copyright (c) 2022 Brandon Miller) - lat/lng is the average of the city's zip codes and the population/density/timezone/ranking columns are empty
  * rebuild it with ```python3 scripts/make_usacities_csv.py USCities.json src/main/resources/usacitiesNoQuotes.csv```
* ```--idxname IDX_cities``` is all that is needed to pick up the matching ```IDX_citiesQueryStrings.properties```, ```IDX_citiesSimpleReturnFields.properties``` and ```IDX_citiesAliasedReturnFields.properties``` files
* add ```--testaggregation true``` to also run FT.AGGREGATE queries against the city data (defined in ```IDX_citiesAggQueryStrings.properties```, ```IDX_citiesAggGroupBy.properties``` and ```IDX_citiesAggSortBy.properties```), or ```--testaggregation true --testft false``` to run only aggregations
``` 
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host redis-14787.homelab.local --port 14787 --idxname IDX_cities --querycountperthread 100 --limitsize 10 --numberofthreads 100 --pausebetweenthreads 100"
```

### And the end results: 
``` 
Across 5476 unique results captured, latencies look like this:
Lowest Recorded roundtrip: [Thread #100: executed query: @zip_codes_or_postal_codes:(POT) (with 0 results and limit size of 10) Execution took: 1 milliseconds]
5th percentile: [Thread #12: executed query: @city:(Pel*) (with 3 results and limit size of 10) Execution took: 2 milliseconds]
10th percentile: [Thread #32: executed query: @zip_codes_or_postal_codes:(P7A|V0J|N6H|N6P) (with 11 results and limit size of 10) Execution took: 2 milliseconds]
25th percentile: [Thread #95: executed query: @zip_codes_or_postal_codes:(E8J) (with 2 results and limit size of 10) Execution took: 2 milliseconds]
50th percentile: [Thread #15: executed query: @city:(Pe*) @geopoint:[-72.05,45.53,500,km] (with 12 results and limit size of 10) Execution took: 4 milliseconds]
75th percentile: [Thread #72: executed query: @zip_codes_or_postal_codes:(R4L) (with 1 results and limit size of 10) Execution took: 5 milliseconds]
90th percentile: [Thread #77: executed query: @city:(Pel*) (with 3 results and limit size of 10) Execution took: 8 milliseconds]
95th percentile: [Thread #53: executed query: @zip_codes_or_postal_codes:(POT) (with 0 results and limit size of 10) Execution took: 12 milliseconds]
Highest Recorded roundtrip: [Thread #35: executed query: @zip_codes_or_postal_codes:(R4L) (with 1 results and limit size of 10) Execution took: 74 milliseconds]

        Throughput per second for the executed Search Queries is approximately: 285

Please check the --> slowlog <-- on your Redis database to determine if any slowness is serverside or driven by client or network limits
```

#### And here is an example of the command needed to run a test using the idx_eventjson* arguments:
```
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host flashme.westus2.redisenterprise.cache.azure.net --port 10000 --user default --password ecjKWg9yaE44kRNiBjo1hoNYL2Y7GEujIunvyYZ+@pM= --idxname idx_eventjson --querycountperthread 100 --limitsize 500 --numberofthreads 20 --pausebetweenthreads 50 --querystringspropfilename idx_eventjsonQueryStrings.properties --simplereturnfieldspropfilename idx_eventjsonSimpleReturnFields.properties --aliasedreturnfieldspropfilename idx_eventjsonAliasedReturnFields.properties"
```

Here is an example command to run a test using TLS (against Azure cache for Redis Enterprise)
``` 
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host searchme.southcentralus.redisenterprise.cache.azure.net --port 10000 --user default --password TfXdPc1I3zauBxWfFpVaqa4DTo0vkqO0JNpzMbAZZuo= --usessl true --usercertpath /Users/owentaylor/wip/security/redis-user-keystore.p12 --usercertpass admin123 --cacertpath /Users/owentaylor/Library/Java/JavaVirtualMachines/openjdk-15.0.1/Contents/Home/lib/security/cacerts --cacertpassword changeit --idxname idx_eventjson --querycountperthread 100 --limitsize 500 --numberofthreads 20 --pausebetweenthreads 50 --querystringspropfilename idx_eventjsonQueryStrings.properties --simplereturnfieldspropfilename idx_eventjsonSimpleReturnFields.properties --aliasedreturnfieldspropfilename idx_eventjsonAliasedReturnFields.properties"
```

#### Skipping TLS certificate verification with ```--insecure```
Like ```redis-cli --insecure```, adding the ```--insecure``` flag (no value needed) alongside ```--usessl true``` makes the client trust any server certificate and skip hostname checks. This is useful for self-signed certificates in test environments - do not use it in production.
* ```--cacertpath``` and ```--cacertpassword``` are ignored when ```--insecure``` is set
* a client certificate is still presented if the ```--usercertpath``` keystore file exists (```--usercertpass``` is its password); otherwise the connection is made without one
```
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--host myredis.example.com --port 10000 --password mypassword --usessl true --insecure --idxname idx_eventjson --querycountperthread 100 --limitsize 500 --numberofthreads 20 --pausebetweenthreads 50 --querystringspropfilename idx_eventjsonQueryStrings.properties --simplereturnfieldspropfilename idx_eventjsonSimpleReturnFields.properties --aliasedreturnfieldspropfilename idx_eventjsonAliasedReturnFields.properties"
```


#### Failover between two Redis databases with ```--failover true```
Adding ```--failover true``` connects to two databases (for example two Active-Active members, or a primary and a standby). All queries go to one database at a time. If a command fails, Jedis' circuit breaker opens and traffic switches to the other database. Each switch prints a ```<< FailoverReporter >>``` message.
* ```--host``` / ```--port``` / ```--user``` / ```--password``` - the first database
* ```--host2``` / ```--port2``` / ```--user2``` / ```--password2``` - the second database (```--port2``` defaults to 6379 and ```--user2``` to ```default```, so set them explicitly)
* ```--maxconnections``` and ```--maxidleconnections``` apply to both
* the test starts against the first database (```--host```) and fails over to the second; the command that hits the failure gets an error, later commands go to the other database
* TLS settings (```--usessl```, ```--insecure``` and the certificate arguments) apply to both databases
* failover is not load balancing; to spread load across several databases, run one instance of this program per database
```
mvn compile exec:java -Dexec.cleanupDaemonThreads=false -Dexec.args="--failover true --host redis-a.example.com --port 12000 --password mypassword --host2 redis-b.example.com --port2 12000 --password2 mypassword --idxname idxa_zew_events --querycountperthread 100 --limitsize 100 --numberofthreads 10 --pausebetweenthreads 50 --maxconnections 10"
```
