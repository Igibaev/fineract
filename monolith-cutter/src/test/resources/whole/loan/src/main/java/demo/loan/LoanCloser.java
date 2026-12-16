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
package demo.loan;

import demo.acct.CloseCommand;
import demo.acct.ReopenCommand;
import demo.acct.WriteOffCommand;
import demo.infra.Command;
import demo.infra.CommandDispatcher;

public class LoanCloser {

    private final CommandDispatcher dispatcher;

    public LoanCloser(CommandDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    public String close() {
        var command = new CloseCommand();
        return dispatcher.dispatch(command);
    }

    public String writeOff() {
        return dispatch(new WriteOffCommand(), "full");
    }

    private String dispatch(Command<?> command, String reason) {
        return reason;
    }

    public String reopen() {
        var command = new ReopenCommand();
        return dispatcher.dispatch(command);
    }
}
