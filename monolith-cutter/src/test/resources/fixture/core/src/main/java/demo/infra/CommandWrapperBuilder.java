/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package demo.infra;

public class CommandWrapperBuilder {

    private String entityName;
    private String actionName;
    private String json;

    public CommandWrapperBuilder createLoan() {
        this.entityName = EntityNames.LOAN;
        this.actionName = EntityNames.ACTION_CREATE;
        return this;
    }

    public CommandWrapperBuilder repayLoan(Long loanId) {
        this.entityName = "LOAN";
        this.actionName = "REPAY";
        return this;
    }

    public CommandWrapperBuilder createClient() {
        this.entityName = "CLIENT";
        this.actionName = "CREATE";
        return this;
    }

    public CommandWrapperBuilder withJson(String json) {
        this.json = json;
        return this;
    }

    public String build() {
        return entityName + ":" + actionName + ":" + json;
    }
}
