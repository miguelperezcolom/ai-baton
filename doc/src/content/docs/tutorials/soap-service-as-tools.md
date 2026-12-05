---
title: "Expose a SOAP service as tools"
description: "Serve operations of a SOAP web service, described by a WSDL, as MCP tools that take and return JSON."
---

Many core systems (banking, insurance, ERP, public administration) still speak SOAP. Baton reads
their WSDL and turns the operations you choose into MCP tools. The model fills in plain JSON and
gets plain JSON back. Baton writes the envelope and namespaces, and reads the response.

This tutorial uses a one-operation calculator service. Replace it with your own WSDL.

## 1. Catalogue the service

Open **APIs as MCP** → **New**: id `calculator`, name `Calculator`, kind `SOAP`. Then give the WSDL
in one of three ways:

- **Spec url**: the WSDL's address, usually ending in `?wsdl`. Imported schemas and WSDLs are
  fetched relative to it.
- **Spec file**: upload the `.wsdl` file.
- **Spec content**: paste it. A pasted WSDL must be self-contained, or import only absolute URLs.

Leave **Base url** empty to call the address in the WSDL's `soap:address`, or set it when this
deployment reaches the service at a different address.

A minimal WSDL to paste:

```xml
<wsdl:definitions xmlns:wsdl="http://schemas.xmlsoap.org/wsdl/" xmlns:soap="http://schemas.xmlsoap.org/wsdl/soap/"
    xmlns:s="http://www.w3.org/2001/XMLSchema" xmlns:tns="http://tempuri.org/" targetNamespace="http://tempuri.org/">
  <wsdl:types>
    <s:schema elementFormDefault="qualified" targetNamespace="http://tempuri.org/">
      <s:element name="Add"><s:complexType><s:sequence>
        <s:element name="intA" type="s:int"/><s:element name="intB" type="s:int"/>
      </s:sequence></s:complexType></s:element>
      <s:element name="AddResponse"><s:complexType><s:sequence>
        <s:element name="AddResult" type="s:int"/>
      </s:sequence></s:complexType></s:element>
    </s:schema>
  </wsdl:types>
  <wsdl:message name="AddIn"><wsdl:part name="parameters" element="tns:Add"/></wsdl:message>
  <wsdl:message name="AddOut"><wsdl:part name="parameters" element="tns:AddResponse"/></wsdl:message>
  <wsdl:portType name="CalculatorSoap">
    <wsdl:operation name="Add">
      <wsdl:documentation>Adds two integers.</wsdl:documentation>
      <wsdl:input message="tns:AddIn"/><wsdl:output message="tns:AddOut"/>
    </wsdl:operation>
  </wsdl:portType>
  <wsdl:binding name="CalculatorSoap" type="tns:CalculatorSoap">
    <soap:binding transport="http://schemas.xmlsoap.org/soap/http"/>
    <wsdl:operation name="Add">
      <soap:operation soapAction="http://tempuri.org/Add" style="document"/>
      <wsdl:input><soap:body use="literal"/></wsdl:input><wsdl:output><soap:body use="literal"/></wsdl:output>
    </wsdl:operation>
  </wsdl:binding>
  <wsdl:service name="Calculator">
    <wsdl:port name="CalculatorSoap" binding="tns:CalculatorSoap">
      <soap:address location="http://calculator.internal/calculator.asmx"/>
    </wsdl:port>
  </wsdl:service>
</wsdl:definitions>
```

## 2. Authentication

A WSDL says nothing about credentials, so a SOAP entry defaults to `None`. Common choices:

- `Basic`: the username here and the password as the secret. Many internal services behind IIS or
  an API gateway expect this.
- `Ws security`: a WS-Security `UsernameToken` (password text) in the SOAP header. The username
  goes here and the password is the secret.
- `Bearer`, `Api key`, `Oauth 2 client credentials` and `Forward caller` work as for REST. They are
  sent as HTTP headers.

## 3. Import and choose

Save, then use **Import operations** (⋯ menu). Operations are listed as `PortName/Operation`, here
`CalculatorSoap/Add`, unticked. Edit the entry, open the row, tick **Exposed**, check the tool name
and description, confirm the row with its **Save**, type the secret if there is one, and save the
entry.

## 4. Call it

The tool's input schema comes from the request element:

```json
{"type":"object","properties":{"intA":{"type":"integer"},"intB":{"type":"integer"}},"required":["intA","intB"]}
```

A call with `{"intA": 40, "intB": 2}` sends this envelope, with the `SOAPAction` header from the
WSDL:

```xml
<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:ns0="http://tempuri.org/">
  <soap:Body><ns0:Add><ns0:intA>40</ns0:intA><ns0:intB>2</ns0:intB></ns0:Add></soap:Body>
</soap:Envelope>
```

The model gets back `{"AddResponse":{"AddResult":"42"}}`. Repeated elements become lists, and
attributes become `@name` keys. A SOAP fault comes back as an error result with the fault's
message, so the model can explain it.

## What is supported

| | |
|---|---|
| WSDL | 1.1, with `wsdl:import`, `xsd:import` and `xsd:include` followed when the WSDL came from a URL. |
| SOAP | 1.1 and 1.2. When a service offers both, 1.1 is used. |
| Styles | document/literal (wrapped and bare) and rpc/literal. rpc/encoded is refused with a message. |
| Schema | sequences, choices (each option optional), groups, complexContent extension, enumerations, `minOccurs`/`maxOccurs`; `xsi:nil` in responses. |
| Not supported | MTOM/attachments, WS-Addressing, signed or encrypted WS-Security, SOAP over JMS. |
