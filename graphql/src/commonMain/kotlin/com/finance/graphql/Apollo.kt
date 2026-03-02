package com.finance.graphql

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.network.http.DefaultHttpEngine
import com.apollographql.apollo.network.ws.WebSocketNetworkTransport
import com.apollographql.apollo.network.ws.GraphQLWsProtocol

val apolloClient = ApolloClient.Builder()
    .serverUrl("http://181.42.160.99:3000/graphql")
    .httpEngine(DefaultHttpEngine(timeoutMillis = 120_000))
    .subscriptionNetworkTransport(
        WebSocketNetworkTransport.Builder()
            .serverUrl("ws://181.42.160.99:3000/graphql")  // note: wss:// not https://
            .protocol(GraphQLWsProtocol.Factory())     // use the graphql-ws protocol
            .build()
    )
    .build()